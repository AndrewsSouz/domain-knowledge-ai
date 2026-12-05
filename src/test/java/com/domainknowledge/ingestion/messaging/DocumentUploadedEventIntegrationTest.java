package com.domainknowledge.ingestion.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.document.model.Document;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.ingestion.model.DocumentUploadedEvent;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.TopicReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.support.serializer.JacksonJsonDeserializer;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O contrato do evento depois do outbox (spec 006, RNF5): o JSON que passou
 * pelo {@code jsonb} chega ao tópico com a chave e os campos de antes, e o
 * deserializador do consumidor devolve o mesmo evento.
 */
@IntegrationTest
class DocumentUploadedEventIntegrationTest {

    @Autowired
    Outbox outbox;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    JdbcClient jdbc;

    @Test
    void topicIsCreatedWithThreePartitions() throws Exception {
        try (AdminClient admin = AdminClient.create(kafkaAdmin.getConfigurationProperties())) {
            var topic = admin.describeTopics(List.of(DocumentUploadedEvent.TOPIC))
                    .allTopicNames().get().get(DocumentUploadedEvent.TOPIC);
            assertThat(topic.partitions()).hasSize(3);
        }
    }

    @Test
    void eventKeyedByDocumentIdKeepsTheContract() {
        DocumentUploadedEvent event = IngestionFixtures.uploadedEvent();

        transaction.executeWithoutResult(status ->
                outbox.append(DocumentUploadedEvent.TOPIC, event.documentId().toString(), event));

        List<ConsumerRecord<String, String>> records =
                TopicReader.recordsWithKey(kafkaAdmin, DocumentUploadedEvent.TOPIC, event.documentId().toString(), 1);
        assertThat(records).hasSize(1);
        ConsumerRecord<String, String> record = records.getFirst();
        assertThat(record.headers().lastHeader("__TypeId__")).isNull();

        JsonNode json = JsonMapper.builder().build().readTree(record.value());
        assertThat(json.get("eventId").asString()).isEqualTo(event.eventId().toString());
        assertThat(json.get("eventType").asString()).isEqualTo("DOCUMENT_UPLOADED");
        assertThat(json.get("occurredAt").asString()).isEqualTo("2026-11-22T14:03:00Z");
        assertThat(json.get("documentId").asString()).isEqualTo(event.documentId().toString());
        assertThat(json.get("version").asInt()).isEqualTo(1);
        assertThat(json.get("storageKey").asString()).isEqualTo(event.storageKey());
        assertThat(json.get("contentType").asString()).isEqualTo("application/pdf");
        assertThat(json.get("sha256").asString()).isEqualTo(event.sha256());

        try (var deserializer = new JacksonJsonDeserializer<>(DocumentUploadedEvent.class)) {
            assertThat(deserializer.deserialize(DocumentUploadedEvent.TOPIC, record.value().getBytes()))
                    .isEqualTo(event);
        }
    }

    /**
     * A V5 monta em SQL o evento dos documentos {@code RECEIVED} de antes do
     * outbox: o consumidor tem que ler esse JSON igual ao da aplicação. Numa
     * transação desfeita, pra o publicador não mandar nada daqui.
     */
    @Test
    void migrationBuildsTheSameEventForOldReceivedDocuments() throws Exception {
        String migration = new ClassPathResource("db/migration/V5__outbox_for_received_documents.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            Document document = lifecycle.register(DocumentFixtures.newDocument());
            jdbc.sql("delete from outbox_event").update();

            jdbc.sql(migration).update();

            String payload = jdbc.sql("select payload::text from outbox_event where message_key = ?")
                    .param(document.getId().toString()).query(String.class).single();
            try (var deserializer = new JacksonJsonDeserializer<>(DocumentUploadedEvent.class)) {
                DocumentUploadedEvent event = deserializer.deserialize(DocumentUploadedEvent.TOPIC, payload.getBytes());
                assertThat(event.documentId()).isEqualTo(document.getId());
                assertThat(event.eventType()).isEqualTo("DOCUMENT_UPLOADED");
                assertThat(event.eventId()).isNotNull();
                assertThat(event.occurredAt()).isNotNull();
                assertThat(event.version()).isEqualTo(1);
                assertThat(event.storageKey()).isEqualTo(document.getStorageKey());
                assertThat(event.contentType()).isEqualTo(document.getContentType());
                assertThat(event.sha256()).isEqualTo(document.getSha256());
            }
        });
    }
}
