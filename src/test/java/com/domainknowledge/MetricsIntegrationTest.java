package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 007, RF5, A3 e A4: depois de um upload indexado, o
 * {@code /actuator/prometheus} tem as métricas da aplicação, e nenhuma
 * etiqueta delas carrega id.
 */
@IntegrationTest
class MetricsIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LABEL = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    private static final Pattern UUID_LIKE = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @LocalServerPort
    int port;

    @Autowired
    DocumentRepository repository;

    @BeforeEach
    void cleanTable() {
        repository.deleteAllInBatch();
    }

    /** A3, parte da indexação: documentos por status, duração e etapas, outbox e espera do limitador. */
    @Test
    void indexingMetricsAfterAnUpload() {
        UUID id = upload();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            List<String> metrics = scrape();
            assertThat(value(metrics, "dka_documents{status=\"INDEXED\"}")).isEqualTo(1);
            assertThat(value(metrics, "dka_documents{status=\"FAILED\"}")).isZero();
            assertThat(value(metrics, "dka_outbox_pending")).isZero();
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_outbox_oldest_age_seconds "));
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_indexing_seconds_count")
                    && line.contains("outcome=\"indexed\""));
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_indexing_extract_seconds_count"));
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_embedding_batch_seconds_count"));
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_indexing_write_seconds_count"));
            assertThat(metrics).anyMatch(line -> line.startsWith("dka_embedding_rate_limit_wait_seconds_count"));
        });
    }

    /** A4: nenhuma etiqueta das métricas dka.* com nome de id ou valor no formato de UUID (RNF1). */
    @Test
    void applicationMetricsCarryNoIds() {
        UUID id = upload();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(repository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentStatus.INDEXED));

        List<String> application = scrape().stream().filter(line -> line.startsWith("dka_")).toList();

        assertThat(application).isNotEmpty();
        for (String line : application) {
            Matcher label = LABEL.matcher(line);
            while (label.find()) {
                assertThat(label.group(1)).as(line).doesNotContainIgnoringCase("id");
                assertThat(UUID_LIKE.matcher(label.group(2)).find()).as(line).isFalse();
            }
        }
    }

    private List<String> scrape() {
        return RestClient.create("http://localhost:" + port).get().uri("/actuator/prometheus")
                .retrieve().body(String.class).lines()
                .filter(line -> !line.startsWith("#"))
                .toList();
    }

    /** O valor de uma série sem etiquetas extras além das dadas (o nome exato, como sai no texto). */
    private static double value(List<String> metrics, String series) {
        return metrics.stream()
                .filter(line -> line.startsWith(series + " "))
                .map(line -> Double.parseDouble(line.substring(series.length() + 1)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Sem a série " + series));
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
}
