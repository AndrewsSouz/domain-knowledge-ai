package com.domainknowledge.evaluation.integration;

import com.domainknowledge.evaluation.exception.ApiCallException;
import com.domainknowledge.evaluation.model.ApiAnswer;
import com.domainknowledge.evaluation.model.RetrievedChunk;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * A aplicação vista pela avaliação: a mesma API de quem usa (spec 007,
 * decisão 6), com os cabeçalhos que o gateway poria (ADR 0011).
 *
 * <p>Provedor no limite responde {@code 503} com {@code Retry-After} (spec
 * 003, RF7): o cliente espera o tempo pedido e repete, até
 * {@value #MAX_ATTEMPTS} tentativas (RF13). Sem {@code Retry-After} (cota do
 * dia, provedor fora), repetir não adianta, e a pergunta fica com erro.
 */
@Slf4j
public class EvaluationClient {

    static final int MAX_ATTEMPTS = 10;

    /** Contador de tokens do Spring AI no formato do Prometheus; a série {@code total} soma entrada e saída. */
    private static final Pattern TOKEN_SERIES =
            Pattern.compile("(?m)^gen_ai_client_token_usage_total\\{([^}]*)}\\s+(\\S+)");

    private final HttpClient http;
    private final URI baseUrl;
    private final String userId;
    private final String groups;
    private final Duration timeout;
    private final Pause pause;
    private final ObjectMapper json = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /** A espera antes de repetir; nos testes, só anota o tempo pedido. */
    @FunctionalInterface
    public interface Pause {
        void pause(Duration duration) throws InterruptedException;
    }

    /**
     * @param timeout tempo máximo de cada requisição; a pergunta passa pelo
     *                embedding e pelo LLM, que tem 30 s e uma repetição
     * @param pause   ausente vale {@link Thread#sleep(Duration)}
     */
    @Builder
    public EvaluationClient(URI baseUrl, String userId, String groups, Duration timeout, Pause pause) {
        this.baseUrl = baseUrl;
        this.userId = userId;
        this.groups = groups;
        this.timeout = timeout == null ? Duration.ofMinutes(2) : timeout;
        this.pause = pause == null ? Thread::sleep : pause;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    /** A aplicação está no ar? Falha logo, antes de começar as perguntas. */
    public void checkUp() {
        send(get("/actuator/health"), "health");
    }

    /** Busca semântica sem LLM e sem limiar ({@code POST /v1/search}). */
    public List<RetrievedChunk> search(String query, int topK) {
        Response response = send(post("/v1/search", Map.of("query", query, "topK", topK)), "busca");
        return read(response.body(), SearchResponse.class).results();
    }

    /** Pergunta avulsa ({@code POST /v1/questions}). */
    public ApiAnswer ask(String question) {
        return answer(send(post("/v1/questions", Map.of("question", question)), "pergunta"));
    }

    public UUID createConversation() {
        Response response = send(post("/v1/conversations", Map.of()), "nova conversa");
        return UUID.fromString(read(response.body(), JsonNode.class).get("id").asString());
    }

    /** Pergunta numa conversa: a resposta traz a pergunta reescrita que foi pra busca. */
    public ApiAnswer askInConversation(UUID conversation, String question) {
        Response response = send(post("/v1/conversations/" + conversation + "/questions",
                Map.of("question", question)), "pergunta na conversa");
        return answer(response);
    }

    /**
     * Tokens do LLM gastos desde a subida da aplicação, lidos do
     * {@code /actuator/prometheus}; 0 antes da primeira chamada ao LLM. A
     * diferença entre duas leituras é o gasto de uma pergunta, se ninguém
     * mais estiver usando a aplicação.
     */
    public double totalTokens() {
        String metrics = send(get("/actuator/prometheus"), "métricas").body();
        double total = 0;
        Matcher matcher = TOKEN_SERIES.matcher(metrics);
        while (matcher.find()) {
            if (matcher.group(1).contains("gen_ai_token_type=\"total\"")) {
                total += Double.parseDouble(matcher.group(2));
            }
        }
        return total;
    }

    private ApiAnswer answer(Response response) {
        return read(response.body(), ApiAnswer.class).toBuilder().elapsed(response.elapsed()).build();
    }

    private HttpRequest get(String path) {
        return request(path).GET().build();
    }

    private HttpRequest post(String path, Map<String, Object> body) {
        return request(path)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(baseUrl.resolve(path))
                .timeout(timeout)
                .header("X-User-Id", userId)
                .header("X-User-Groups", groups);
    }

    private Response send(HttpRequest request, String what) {
        for (int attempt = 1; ; attempt++) {
            long start = System.nanoTime();
            HttpResponse<String> response = exchange(request);
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            int status = response.statusCode();
            if (status / 100 == 2) {
                return new Response(response.body(), elapsed);
            }
            String problem = "%s respondeu %d: %s".formatted(what, status, problem(response.body()));
            Optional<Duration> retryAfter = status == 503 ? retryAfter(response) : Optional.empty();
            if (retryAfter.isEmpty()) {
                throw new ApiCallException(status, problem);
            }
            if (attempt == MAX_ATTEMPTS) {
                throw new ApiCallException(status, problem + " (" + MAX_ATTEMPTS + " tentativas)");
            }
            log.info("{}; esperando {} s pra repetir (tentativa {} de {})",
                    problem, retryAfter.get().toSeconds(), attempt + 1, MAX_ATTEMPTS);
            waitFor(retryAfter.get());
        }
    }

    private HttpResponse<String> exchange(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (ConnectException e) {
            throw new ApiCallException("a aplicação não está no ar em " + baseUrl + " (./gradlew bootRun)", e);
        } catch (IOException e) {
            throw new ApiCallException("sem resposta de " + request.uri() + ": " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiCallException("interrompida esperando " + request.uri(), e);
        }
    }

    private void waitFor(Duration duration) {
        try {
            pause.pause(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiCallException("interrompida na espera do Retry-After", e);
        }
    }

    /** Só segundos: o {@code Retry-After} em data não é usado pela aplicação. */
    private static Optional<Duration> retryAfter(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .filter(value -> value.matches("\\d+"))
                .map(value -> Duration.ofSeconds(Long.parseLong(value)));
    }

    /** O título e o detalhe do Problem Details; o corpo cru, se não for um. */
    private String problem(String body) {
        try {
            JsonNode problem = json.readTree(body);
            if (problem.hasNonNull("title")) {
                String detail = problem.hasNonNull("detail") ? " (" + problem.get("detail").asString() + ")" : "";
                return problem.get("title").asString() + detail;
            }
        } catch (JacksonException e) {
            // não era JSON: vale o corpo cru, abaixo
        }
        return body.isBlank() ? "sem corpo" : body.strip();
    }

    private <T> T read(String body, Class<T> type) {
        try {
            return json.readValue(body, type);
        } catch (JacksonException e) {
            throw new ApiCallException(200, "resposta fora do formato esperado: " + e.getOriginalMessage());
        }
    }

    private record Response(String body, Duration elapsed) {
    }

    record SearchResponse(List<RetrievedChunk> results) {
    }
}
