package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.ingestion.model.UploadRequest;
import com.domainknowledge.ingestion.service.DocumentUploadService;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IngestionFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Logs com o documentId (RNF3), quem pediu (spec 004, RNF2) e o id do trace
 * (spec 007, RF8), e health com cada componente (RNF4).
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityIntegrationTest {

    private static final Pattern TRACED_LINE = Pattern.compile("INFO \\[ana-trace] \\[[0-9a-f]{32}] ");

    @LocalServerPort
    int port;

    @Autowired
    DocumentUploadService uploadService;

    @Autowired
    DocumentRepository repository;

    @BeforeEach
    void cleanTable() {
        repository.deleteAllInBatch();
    }

    /** RNF3: as linhas do fluxo saem com [documentId], do upload ao consumidor. */
    @Test
    void everyLineOfTheFlowCarriesTheDocumentId(CapturedOutput output) throws IOException {
        ClassPathResource pdf = new ClassPathResource("fixtures/sample.pdf");
        UUID id = uploadService.upload(UploadRequest.builder().caller(IngestionFixtures.TEST_CALLER)
                .originalFilename("regras.pdf").sizeBytes(pdf.contentLength()).content(pdf)
                .build()).document().getId();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));

        String tag = "[" + id + "]";
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines()
                .filter(line -> line.contains(tag)))
                .anyMatch(line -> line.contains("Documento registrado"))      // upload (HTTP)
                .anyMatch(line -> line.contains("Evento publicado"))          // outbox
                .anyMatch(line -> line.contains("recebido"))                  // consumidor
                .anyMatch(line -> line.contains("Texto extraído"))            // indexador
                .anyMatch(line -> line.contains("indexado")));                // fim
    }

    /**
     * Spec 004, RNF2 e A8: as linhas de uma requisição saem com quem pediu,
     * posto no MDC pelo filtro que roda depois da cadeia do Spring Security.
     */
    @Test
    void linesOfARequestCarryTheUserId(CapturedOutput output) {
        ApiClient.as(port, "ana-logs", "todos").post().uri("/v1/search")
                .contentType(MediaType.APPLICATION_JSON).body("{\"query\": \"trample\"}")
                .retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines())
                .anyMatch(line -> line.contains("[ana-logs]") && line.contains("Busca com topK")));
    }

    /**
     * Spec 007, RF8 e A7: a linha de uma requisição leva o id do trace (32
     * dígitos hexadecimais) ao lado de quem pediu, pra ir do log ao trace.
     */
    @Test
    void linesOfARequestCarryTheTraceId(CapturedOutput output) {
        ApiClient.as(port, "ana-trace", "todos").post().uri("/v1/search")
                .contentType(MediaType.APPLICATION_JSON).body("{\"query\": \"trample\"}")
                .retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(output.getOut().lines())
                .anyMatch(line -> TRACED_LINE.matcher(line).find() && line.contains("Busca com topK")));
    }

    /** Spec 007, RF5: as métricas no formato do Prometheus, abertas como o health (ADR 0011). */
    @Test
    void prometheusEndpointIsOpen() {
        String body = RestClient.create("http://localhost:" + port)
                .get().uri("/actuator/prometheus").retrieve().body(String.class);

        assertThat(body).contains("jvm_memory_used_bytes").contains("process_uptime_seconds");
    }

    /** RNF4: health com banco, Kafka, storage e MongoDB (spec 005), sem expor os detalhes de cada um. */
    @Test
    void healthShowsEachComponentWithoutDetails() {
        String body = RestClient.create("http://localhost:" + port)
                .get().uri("/actuator/health").retrieve().body(String.class);

        JsonNode health = JsonMapper.builder().build().readTree(body);
        assertThat(health.get("status").asString()).isEqualTo("UP");
        for (String component : new String[] {"db", "kafka", "storage", "mongo"}) {
            JsonNode node = health.get("components").get(component);
            assertThat(node.get("status").asString()).as(component).isEqualTo("UP");
            assertThat(node.has("details")).as(component + " sem detalhes").isFalse();
        }
    }
}
