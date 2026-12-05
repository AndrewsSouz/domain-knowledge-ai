package com.domainknowledge.ingestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.ScriptedEmbeddingIntegration;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reprocesso pelo HTTP (spec 006, A6 e A7): o documento da Ana falha pela
 * cota do embedding, a Bia (no mesmo grupo) e o Edu (fora dele) não
 * reprocessam, a Ana reprocessa e ele termina {@code INDEXED} sem reenviar o
 * arquivo.
 */
@IntegrationTest
class DocumentReprocessIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    DocumentRepository documents;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ScriptedEmbeddingIntegration embedding;

    @Autowired
    JdbcClient jdbc;

    private RestClient ana;

    @BeforeEach
    void setUp() {
        documents.deleteAllInBatch();
        embedding.reset();
        ana = ApiClient.as(port, "ana", "rh");
    }

    @Test
    void ownerReprocessesAFailedDocumentWithoutSendingTheFileAgain() {
        embedding.failNext(new EmbeddingQuotaExhaustedException());
        UUID id = upload(ana, "rh");
        awaitStatus(id, DocumentStatus.FAILED);
        assertThat(documents.findById(id).orElseThrow().getErrorMessage()).contains("Cota diária");

        // A7: quem lê mas não enviou, e quem nem lê.
        assertThat(reprocess(ApiClient.as(port, "bia", "rh"), id).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(reprocess(ApiClient.as(port, "edu", "financeiro"), id).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.FAILED);

        // A6: a dona reprocessa.
        ResponseEntity<String> accepted = reprocess(ana, id);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(JSON.readTree(accepted.getBody()).get("status").asString()).isEqualTo("RECEIVED");
        awaitStatus(id, DocumentStatus.INDEXED);
        Document indexed = documents.findById(id).orElseThrow();
        assertThat(indexed.getErrorMessage()).isNull();
        assertThat(jdbc.sql("select count(*) from chunk where document_id = ?").param(id)
                .query(Integer.class).single()).isPositive();

        // A7: já INDEXED.
        ResponseEntity<String> conflict = reprocess(ana, id);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(JSON.readTree(conflict.getBody()).get("detail").asString())
                .isEqualTo("O documento está INDEXED; só documento FAILED é reprocessado");
    }

    /** A7: documento de antes da 0.4.0, sem dono, no grupo todos. */
    @Test
    void documentWithoutOwnerIsNotReprocessed() {
        Document legacy = lifecycle.register(DocumentFixtures.newDocument());
        jdbc.sql("update document set status = 'FAILED', groups = '{todos}' where id = ?")
                .param(legacy.getId()).update();

        assertThat(reprocess(ApiClient.as(port, "ana", "todos"), legacy.getId()).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private UUID upload(RestClient http, String... groups) {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        body.part("file", new ClassPathResource("fixtures/sample.pdf")).filename("regras.pdf");
        for (String group : groups) {
            body.part("groups", group);
        }
        ResponseEntity<String> response = http.post().uri("/v1/documents")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body.build())
                .retrieve().toEntity(String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        return UUID.fromString(JSON.readTree(response.getBody()).get("id").asString());
    }

    private static ResponseEntity<String> reprocess(RestClient http, UUID id) {
        return http.post().uri("/v1/documents/{id}/reprocess", id).retrieve().toEntity(String.class);
    }

    private void awaitStatus(UUID id, DocumentStatus status) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(documents.findById(id).orElseThrow().getStatus()).isEqualTo(status));
    }
}
