package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 007, RF6 e A5 (ADR 0014): o upload abre um trace que atravessa o
 * outbox e o Kafka até a indexação, mesmo quando o evento espera o Kafka
 * voltar.
 */
@IntegrationTest
class TracingIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AttributeKey<String> OUTBOX_KEY = AttributeKey.stringKey("outbox.key");

    @LocalServerPort
    int port;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    KafkaContainer kafka;

    @Autowired
    DocumentRepository repository;

    @BeforeEach
    void setUp() {
        repository.deleteAllInBatch();
        spans.reset();
    }

    @Test
    void uploadPublicationAndIndexingShareOneTrace() {
        UUID id = upload();

        assertOneTraceFromUploadToIndexing(id);
    }

    /** O evento espera o Kafka no outbox; quando ele volta, a publicação continua o trace do upload. */
    @Test
    void traceSurvivesAKafkaOutage() {
        UUID id;
        pauseKafka();
        try {
            id = upload();
            await().atMost(Duration.ofSeconds(20)).until(() -> !publications(id).isEmpty());
        } finally {
            unpauseKafka();
        }

        assertOneTraceFromUploadToIndexing(id);
        assertThat(publications(id)).as("a tentativa com o Kafka fora e a que publicou").hasSizeGreaterThan(1);
    }

    /**
     * O trace da publicação tem a requisição do upload, o envio pro Kafka e o
     * processamento no consumidor. Toda tentativa de publicar o evento, a que
     * falhou com o Kafka fora e a que deu certo, fica no mesmo trace.
     */
    private void assertOneTraceFromUploadToIndexing(UUID id) {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            List<SpanData> published = publications(id);
            assertThat(published).isNotEmpty();
            String traceId = published.getFirst().getTraceId();
            assertThat(published).extracting(SpanData::getTraceId).containsOnly(traceId);
            assertThat(spans.getFinishedSpanItems())
                    .filteredOn(span -> span.getTraceId().equals(traceId))
                    .extracting(SpanData::getName)
                    .contains("http post /v1/documents", "outbox publish",
                            "document-uploaded send", "document-uploaded process");
        });
    }

    private List<SpanData> publications(UUID id) {
        return spans.getFinishedSpanItems().stream()
                .filter(span -> span.getName().equals("outbox publish"))
                .filter(span -> id.toString().equals(span.getAttributes().get(OUTBOX_KEY)))
                .toList();
    }

    private UUID upload() {
        MultipartBodyBuilder body = new MultipartBodyBuilder();
        body.part("file", new ClassPathResource("fixtures/sample.pdf")).filename("regras.pdf");
        String response = ApiClient.forPort(port).post().uri("/v1/documents")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(body.build())
                .retrieve().body(String.class);
        return UUID.fromString(JSON.readTree(response).get("id").asString());
    }

    private void pauseKafka() {
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
    }

    private void unpauseKafka() {
        kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
    }
}
