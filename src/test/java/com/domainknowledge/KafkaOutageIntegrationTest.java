package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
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
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 006, A3 (substitui o A8 da spec 001): o Kafka cai de verdade (o
 * container é pausado). O upload responde 202 na hora, com o documento
 * {@code RECEIVED} e o evento esperando no outbox; o publicador tenta e
 * registra a falha. Com o Kafka de volta, o evento sai sozinho e o documento
 * termina {@code INDEXED}, sem reenviar nada.
 */
@IntegrationTest
class KafkaOutageIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    int port;

    @Autowired
    KafkaContainer kafka;

    @Autowired
    DocumentRepository repository;

    @Autowired
    JdbcClient jdbc;

    private RestClient http;

    @BeforeEach
    void setUp() {
        repository.deleteAllInBatch();
        http = ApiClient.forPort(port);
    }

    @Test
    void uploadDuringKafkaOutageIsPublishedWhenKafkaComesBack() {
        UUID id;
        pauseKafka();
        try {
            long start = System.nanoTime();
            ResponseEntity<String> duringOutage = upload();
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

            assertThat(duringOutage.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
            // A requisição não chama o Kafka: nada de esperar o timeout do producer.
            assertThat(elapsed).isLessThan(Duration.ofSeconds(3));
            JsonNode document = JSON.readTree(duringOutage.getBody());
            assertThat(document.get("status").asString()).isEqualTo("RECEIVED");
            id = UUID.fromString(document.get("id").asString());

            // O publicador tenta, o Kafka não responde, a falha fica registrada.
            await().atMost(Duration.ofSeconds(20)).until(() -> attempts(id) > 0);
            assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.RECEIVED);
        } finally {
            unpauseKafka();
        }

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));
        assertThat(repository.count()).isEqualTo(1);
    }

    private int attempts(UUID documentId) {
        return jdbc.sql("select coalesce(max(attempts), 0) from outbox_event where message_key = ?")
                .param(documentId.toString())
                .query(Integer.class).single();
    }

    private ResponseEntity<String> upload() {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        body.part("file", new ClassPathResource("fixtures/sample.pdf")).filename("regras.pdf");
        return http.post().uri("/v1/documents")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body.build())
                .retrieve().toEntity(String.class);
    }

    private void pauseKafka() {
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
    }

    private void unpauseKafka() {
        kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
    }
}
