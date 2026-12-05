package com.domainknowledge.ingestion.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.model.NewDocument;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Documento e evento na mesma transação, e o evento repetido (spec 006, A1 e A4). */
@IntegrationTest
class DocumentEnqueuerIntegrationTest {

    @Autowired
    DocumentEnqueuer enqueuer;

    @Autowired
    DocumentUploadService uploads;

    @Autowired
    DocumentRepository documents;

    @Autowired
    Outbox outbox;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void clean() {
        documents.deleteAllInBatch();
    }

    @Test
    void documentAndEventAreStoredTogether() {
        NewDocument data = DocumentFixtures.newDocument();

        Document document = enqueuer.registerAndEnqueue(data);

        assertThat(document.getStatus()).isEqualTo(DocumentStatus.RECEIVED);
        assertThat(eventsOf(data.id())).isEqualTo(1);
    }

    /**
     * A1: o insert do evento falha de verdade (uma restrição só pra chave deste
     * documento, criada e apagada no teste) e o documento some junto.
     */
    @Test
    void failureToStoreTheEventUndoesTheDocument() {
        NewDocument data = DocumentFixtures.newDocument();
        jdbc.sql("alter table outbox_event add constraint ck_outbox_a1_test check (message_key <> '"
                + data.id() + "') not valid").update();
        try {
            assertThatThrownBy(() -> enqueuer.registerAndEnqueue(data))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.sql("alter table outbox_event drop constraint ck_outbox_a1_test").update();
        }

        assertThat(documents.findById(data.id())).isEmpty();
        assertThat(eventsOf(data.id())).isZero();
    }

    /**
     * A4: o publicador caiu depois de publicar e antes de confirmar, e o mesmo
     * evento sai de novo. O consumidor ignora o documento já {@code INDEXED}, e
     * os trechos continuam uma vez só.
     */
    @Test
    void republishedEventIndexesTheDocumentOnce() throws IOException {
        UUID id = uploads.upload(samplePdf()).document().getId();
        awaitStatus(id, DocumentStatus.INDEXED);
        List<String> chunksBefore = chunkIds(id);
        Instant updatedBefore = documents.findById(id).orElseThrow().getUpdatedAt();

        Document document = documents.findById(id).orElseThrow();
        transaction.executeWithoutResult(status -> outbox.append(DocumentUploadedEvent.TOPIC, id.toString(),
                DocumentUploadedEvent.of(document, Instant.now())));
        await().atMost(Duration.ofSeconds(10)).until(() -> publishedEventsOf(id) == 2);

        // Dá tempo pro consumidor receber a repetição: nada pode mudar nesse meio.
        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(4)).untilAsserted(() -> {
            Document after = documents.findById(id).orElseThrow();
            assertThat(after.getStatus()).isEqualTo(DocumentStatus.INDEXED);
            assertThat(after.getUpdatedAt()).isEqualTo(updatedBefore);
            assertThat(chunkIds(id)).isEqualTo(chunksBefore);
        });
    }

    private int eventsOf(UUID documentId) {
        return jdbc.sql("select count(*) from outbox_event where message_key = ?")
                .param(documentId.toString()).query(Integer.class).single();
    }

    private int publishedEventsOf(UUID documentId) {
        return jdbc.sql("select count(*) from outbox_event where message_key = ? and published_at is not null")
                .param(documentId.toString()).query(Integer.class).single();
    }

    private List<String> chunkIds(UUID documentId) {
        return jdbc.sql("select id from chunk where document_id = ? order by chunk_index")
                .param(documentId).query(String.class).list();
    }

    private void awaitStatus(UUID id, DocumentStatus status) {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(status));
    }

    private static UploadRequest samplePdf() throws IOException {
        ClassPathResource resource = new ClassPathResource("fixtures/sample.pdf");
        return UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename("regras.pdf")
                .sizeBytes(resource.contentLength())
                .content(resource)
                .build();
    }
}
