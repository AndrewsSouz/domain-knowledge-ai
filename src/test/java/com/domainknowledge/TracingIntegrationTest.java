package com.domainknowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.conversation.model.Conversation;
import com.domainknowledge.document.model.DocumentStatus;
import com.domainknowledge.document.repository.DocumentRepository;
import com.domainknowledge.document.service.DocumentLifecycle;
import com.domainknowledge.indexing.repository.ChunkRepository;
import com.domainknowledge.support.ApiClient;
import com.domainknowledge.support.ChunkFixtures;
import com.domainknowledge.support.DocumentFixtures;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.ScriptedChatModel;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spec 007, RF6 e A5 (ADR 0014): o upload abre um trace que atravessa o
 * outbox e o Kafka até a indexação, mesmo quando o evento espera o Kafka
 * voltar. RF7 e A6: a pergunta numa conversa tem um span por etapa.
 */
@IntegrationTest
class TracingIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AttributeKey<String> OUTBOX_KEY = AttributeKey.stringKey("outbox.key");
    private static final String BONUS = "O bônus de fim de ano é de dois salários.";
    private static final String MID_YEAR = "Quem entrou no meio do ano recebe o bônus proporcional.";

    @LocalServerPort
    int port;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    KafkaContainer kafka;

    @Autowired
    DocumentRepository repository;

    @Autowired
    MongoTemplate mongo;

    @Autowired
    DocumentLifecycle lifecycle;

    @Autowired
    ChunkRepository chunks;

    @Autowired
    ScriptedChatModel llm;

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
    /**
     * A6: a continuação numa conversa (com reescrita) gera um trace com a
     * leitura do histórico, a reescrita, o embedding, a busca e o LLM. O
     * embedding fake acha o trecho de texto igual à pergunta, e a reescrita
     * roteirizada é o texto do segundo trecho.
     */
    @Test
    void conversationQuestionHasASpanPerStep() {
        mongo.remove(new Query(), Conversation.class);
        llm.reset();
        ChunkFixtures.documentWithChunk(lifecycle, chunks, DocumentFixtures.ownedBy("carla", "rh"), BONUS,
                DocumentStatus.INDEXED);
        ChunkFixtures.documentWithChunk(lifecycle, chunks, DocumentFixtures.ownedBy("carla", "rh"), MID_YEAR,
                DocumentStatus.INDEXED);
        RestClient ana = ApiClient.as(port, "ana", "rh");
        String conversation = JSON.readTree(ana.post().uri("/v1/conversations").retrieve().body(String.class))
                .get("id").asString();
        ask(ana, conversation, BONUS);
        llm.answerNext(MID_YEAR);
        spans.reset();

        ask(ana, conversation, "e pra quem entrou em julho?");

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            String traceId = spans.getFinishedSpanItems().stream()
                    .filter(span -> span.getName().equals("question rewrite"))
                    .map(SpanData::getTraceId)
                    .findFirst().orElseThrow();
            assertThat(spans.getFinishedSpanItems())
                    .filteredOn(span -> span.getTraceId().equals(traceId))
                    .extracting(SpanData::getName)
                    .contains("http post /v1/conversations/{id}/questions", "question history", "question rewrite",
                            "question embedding", "question retrieval", "spring_ai chat_client");
        });
    }

    /**
     * D1 da fatia 7: a leitura das métricas pelo Prometheus (a cada 15 s) e o
     * health não abrem trace, e os filtros do Spring Security não viram span.
     */
    @Test
    void actuatorAndSecurityFiltersDoNotOpenSpans() {
        RestClient actuator = RestClient.create("http://localhost:" + port);
        actuator.get().uri("/actuator/prometheus").retrieve().toBodilessEntity();
        actuator.get().uri("/actuator/health").retrieve().toBodilessEntity();
        ApiClient.forPort(port).get().uri("/v1/documents").retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(spans.getFinishedSpanItems())
                .extracting(SpanData::getName).contains("http get /v1/documents"));
        assertThat(spans.getFinishedSpanItems()).extracting(SpanData::getName)
                .noneMatch(name -> name.contains("/actuator"))
                .noneMatch(name -> name.contains("security") || name.contains("authorize"));
    }

    /** As tarefas agendadas (outbox, gauges) não abrem trace: seriam dezenas por minuto, vazios. */
    @Test
    void scheduledTasksDoNotOpenTraces() {
        await().pollDelay(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(spans.getFinishedSpanItems()).extracting(SpanData::getName)
                        .noneMatch(name -> name.startsWith("task ")));
    }

    private static void ask(RestClient client, String conversation, String question) {
        client.post().uri("/v1/conversations/{id}/questions", conversation)
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.writeValueAsString(Map.of("question", question)))
                .retrieve().toBodilessEntity();
    }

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
