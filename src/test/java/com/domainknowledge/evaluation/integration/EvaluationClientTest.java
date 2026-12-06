package com.domainknowledge.evaluation.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.evaluation.exception.ApiCallException;
import com.domainknowledge.evaluation.model.ApiAnswer;
import com.domainknowledge.evaluation.model.RetrievedChunk;
import com.domainknowledge.support.FakeApplicationApi;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A avaliação falando com a API (spec 007, plan §7.1; RF13). */
class EvaluationClientTest {

    private static final String CONVERSATION = "7d2a3c1e-0b6f-4c1e-9f86-d08a1b2c3d4e";

    private final FakeApplicationApi api = FakeApplicationApi.start();
    private final List<Duration> pauses = new CopyOnWriteArrayList<>();
    private final EvaluationClient client = EvaluationClient.builder()
            .baseUrl(api.uri())
            .userId("avaliacao")
            .groups("todos")
            .pause(pauses::add)
            .build();

    @AfterEach
    void stop() {
        api.close();
    }

    @Test
    void searchSendsTheGatewayHeadersAndReadsTheChunks() {
        api.reply("POST /v1/search", 200, """
                {"results": [{"documentId": "3f2a", "documentTitle": "Comprehensive Rules", "chunkIndex": 303,
                              "content": "702.19. Trample", "pageStart": 150, "pageEnd": 151, "score": 0.71}]}
                """);

        List<RetrievedChunk> chunks = client.search("How does trample work?", 5);

        assertThat(chunks).containsExactly(RetrievedChunk.builder()
                .documentTitle("Comprehensive Rules").chunkIndex(303).content("702.19. Trample").score(0.71).build());
        FakeApplicationApi.Received request = api.received("POST /v1/search").getFirst();
        assertThat(request.headers()).containsEntry("x-user-id", "avaliacao").containsEntry("x-user-groups", "todos");
        assertThat(request.body()).contains("\"query\":\"How does trample work?\"").contains("\"topK\":5");
    }

    @Test
    void askReadsTheAnswerAndMeasuresTheTime() {
        api.reply("POST /v1/questions", 200, """
                {"answered": true, "answer": "Trample... [1]",
                 "sources": [{"number": 1, "documentTitle": "Comprehensive Rules", "chunkIndex": 304,
                              "content": "702.19b The controller...", "score": 0.74}]}
                """);

        ApiAnswer answer = client.ask("How does trample work?");

        assertThat(answer.answered()).isTrue();
        assertThat(answer.sources()).extracting(RetrievedChunk::chunkIndex).containsExactly(304);
        assertThat(answer.rewrittenQuestion()).isNull();
        assertThat(answer.elapsed()).isPositive();
    }

    @Test
    void conversationReturnsTheRewrittenQuestion() {
        api.reply("POST /v1/conversations", 201, "{\"id\": \"" + CONVERSATION + "\", \"createdAt\": \"2026-12-06T10:00:00Z\"}")
                .reply("POST /v1/conversations/" + CONVERSATION + "/questions", 200, """
                        {"answered": true, "answer": "...", "sources": [],
                         "rewrittenQuestion": "How do trample and first strike work together?"}
                        """);

        UUID conversation = client.createConversation();
        ApiAnswer answer = client.askInConversation(conversation, "And if it also has first strike?");

        assertThat(conversation).isEqualTo(UUID.fromString(CONVERSATION));
        assertThat(answer.rewrittenQuestion()).isEqualTo("How do trample and first strike work together?");
    }

    /** Provedor no limite: espera o Retry-After e repete (RF13). */
    @Test
    void serviceUnavailableWithRetryAfterWaitsAndRepeats() {
        api.reply("POST /v1/questions", 503, "{\"title\": \"Provedor do LLM no limite\"}", Map.of("Retry-After", "7"))
                .reply("POST /v1/questions", 200, "{\"answered\": false, \"answer\": \"Não encontrei\", \"sources\": []}");

        ApiAnswer answer = client.ask("Qual é a carta mais cara?");

        assertThat(answer.answered()).isFalse();
        assertThat(pauses).containsExactly(Duration.ofSeconds(7));
        assertThat(api.received("POST /v1/questions")).hasSize(2);
    }

    /** Cota do dia ou provedor fora: repetir não adianta. */
    @Test
    void serviceUnavailableWithoutRetryAfterFails() {
        api.reply("POST /v1/questions", 503, """
                {"title": "Cota do provedor do LLM esgotada", "detail": "A cota diária do provedor do LLM acabou."}
                """);

        assertThatThrownBy(() -> client.ask("?"))
                .isInstanceOfSatisfying(ApiCallException.class, e -> assertThat(e.getStatus()).isEqualTo(503))
                .hasMessage("pergunta respondeu 503: Cota do provedor do LLM esgotada (A cota diária do provedor do LLM acabou.)");
        assertThat(pauses).isEmpty();
    }

    @Test
    void givesUpAfterTheLastAttempt() {
        api.reply("POST /v1/search", 503, "{\"title\": \"Provedor de embedding no limite\"}", Map.of("Retry-After", "1"));

        assertThatThrownBy(() -> client.search("?", 5))
                .isInstanceOf(ApiCallException.class)
                .hasMessageEndingWith("(" + EvaluationClient.MAX_ATTEMPTS + " tentativas)");
        assertThat(pauses).hasSize(EvaluationClient.MAX_ATTEMPTS - 1);
    }

    @Test
    void otherErrorsFailWithTheProblem() {
        api.reply("POST /v1/questions", 502, "{\"title\": \"Resposta do LLM fora do formato\"}");

        assertThatThrownBy(() -> client.ask("?"))
                .isInstanceOfSatisfying(ApiCallException.class, e -> assertThat(e.getStatus()).isEqualTo(502))
                .hasMessage("pergunta respondeu 502: Resposta do LLM fora do formato");
    }

    @Test
    void totalTokensSumsOnlyTheTotalSeries() {
        api.reply("GET /actuator/prometheus", 200, """
                # TYPE gen_ai_client_token_usage_total counter
                gen_ai_client_token_usage_total{gen_ai_operation_name="chat",gen_ai_token_type="input"} 1800.0
                gen_ai_client_token_usage_total{gen_ai_operation_name="chat",gen_ai_token_type="output"} 400.0
                gen_ai_client_token_usage_total{gen_ai_operation_name="chat",gen_ai_token_type="total"} 2200.0
                gen_ai_client_token_usage_total{gen_ai_operation_name="framework",gen_ai_token_type="total"} 300.0
                http_server_requests_seconds_count{uri="/v1/questions"} 4.0
                """);

        assertThat(client.totalTokens()).isEqualTo(2500.0);
    }

    @Test
    void noTokensBeforeTheFirstCallToTheLlm() {
        api.reply("GET /actuator/prometheus", 200, "http_server_requests_seconds_count{uri=\"/v1/search\"} 1.0\n");

        assertThat(client.totalTokens()).isZero();
    }

    @Test
    void applicationDown() {
        api.close();

        assertThatThrownBy(client::checkUp)
                .isInstanceOfSatisfying(ApiCallException.class, e -> assertThat(e.getStatus()).isZero())
                .hasMessage("a aplicação não está no ar em " + api.uri() + " (./gradlew bootRun)");
    }
}
