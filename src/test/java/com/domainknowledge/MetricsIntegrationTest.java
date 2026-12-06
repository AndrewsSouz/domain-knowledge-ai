package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.ChunkFixtures;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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
 * Spec 007, RF5, A3 e A4: depois de um upload indexado e de perguntas, o
 * {@code /actuator/prometheus} tem as métricas da aplicação, e nenhuma
 * etiqueta delas carrega id.
 */
@IntegrationTest
class MetricsIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EXCERPT = "Diária de hotel de até R$ 400 por noite em viagem a trabalho.";
    private static final String ANSWERED = "dka_questions_total{kind=\"standalone\",outcome=\"answered\"}";
    private static final String BELOW_THRESHOLD =
            "dka_questions_total{kind=\"standalone\",outcome=\"below.threshold\"}";
    private static final Pattern LABEL = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    private static final Pattern UUID_LIKE = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @LocalServerPort
    int port;

    @Autowired
    DocumentRepository repository;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ChunkRepository chunks;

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

    /**
     * A3, parte das perguntas: uma respondida e uma sem trecho acima do
     * limiar, contadas separadas, e a duração das etapas. O registro é um só
     * pra suíte inteira: o teste compara antes e depois.
     */
    @Test
    void questionMetricsSeparateAnsweredFromBelowThreshold() {
        ChunkFixtures.documentWithChunk(lifecycle, chunks, DocumentFixtures.ownedBy(ApiClient.TEST_USER),
                EXCERPT, DocumentStatus.INDEXED);
        List<String> before = scrape();

        ask(EXCERPT);
        ask("qual a receita de bolo de cenoura?");

        List<String> after = scrape();
        assertThat(valueOrZero(after, ANSWERED) - valueOrZero(before, ANSWERED)).isEqualTo(1);
        assertThat(valueOrZero(after, BELOW_THRESHOLD) - valueOrZero(before, BELOW_THRESHOLD)).isEqualTo(1);
        assertThat(after).anyMatch(line -> line.startsWith("dka_question_embedding_seconds_count"));
        assertThat(after).anyMatch(line -> line.startsWith("dka_question_retrieval_seconds_count"));
    }

    /**
     * D1 da fatia 7: no formato OpenMetrics, cada série diz quando nasceu
     * ({@code _created}), pro Prometheus pôr um zero nesse instante. Sem
     * isso, o contador que aparece já valendo 1 fica fora do {@code rate()}.
     */
    @Test
    void openMetricsCarriesTheCreationOfEachSeries() {
        ask("qual a receita de bolo de cenoura?");

        String body = RestClient.create("http://localhost:" + port).get().uri("/actuator/prometheus")
                .header("Accept", "application/openmetrics-text; version=1.0.0; charset=utf-8")
                .retrieve().body(String.class);

        assertThat(body).contains("dka_questions_created{kind=\"standalone\",outcome=\"below.threshold\"}");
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

    private void ask(String question) {
        ApiClient.forPort(port).post().uri("/v1/questions").contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("question", question)))
                .retrieve().toBodilessEntity();
    }

    private static double valueOrZero(List<String> metrics, String series) {
        return metrics.stream().anyMatch(line -> line.startsWith(series + " ")) ? value(metrics, series) : 0;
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
