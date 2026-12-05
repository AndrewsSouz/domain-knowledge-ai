package com.domainknowledge.infrastructure.ai.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.infrastructure.ai.advisor.ProviderErrorAdvisor;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.translator.GeminiChatErrorTranslator;
import com.domainknowledge.infrastructure.ai.translator.GenericChatErrorTranslator;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.core.io.ClassPathResource;

/**
 * O Gemini de verdade (o {@code GoogleGenAiChatModel} do Spring AI com o
 * {@code Client} do SDK) contra um servidor HTTP local, sem rede: conta
 * quantas requisições chegam (spec 003, A6). Prova que o SDK não repete
 * sozinho (plan §1, item 4): com o padrão dele, um {@code 429} viraria 5
 * requisições.
 */
class GeminiChatClientTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);

    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private final List<Duration> sleeps = new ArrayList<>();
    private HttpServer server;
    private ChatClient chatClient;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Reply reply = replies.poll();
            if (reply == null) {
                reply = new Reply(500, "{}", Duration.ZERO);
            }
            sleep(reply.delay());
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            } catch (IOException clientGaveUp) {
                // O cliente desistiu pelo timeout.
            }
        });
        server.start();

        var client = GeminiChatConfiguration.client(
                "test-key", TIMEOUT, "http://localhost:%d/".formatted(server.getAddress().getPort()));
        var model = GoogleGenAiChatModel.builder()
                .genAiClient(client)
                .options(GoogleGenAiChatOptions.builder().model("gemini-3.8-flash").build())
                .build();
        var advisor = ProviderErrorAdvisor.builder()
                .translators(List.of(new GeminiChatErrorTranslator(DEFAULT_RETRY_AFTER)))
                .fallback(new GenericChatErrorTranslator(DEFAULT_RETRY_AFTER))
                .sleeper(sleeps::add)
                .maxRateLimitWait(Duration.ofSeconds(5))
                .meters(new SimpleMeterRegistry())
                .build();
        chatClient = ChatClient.builder(model).defaultAdvisors(advisor).build();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void answerArrivesWithTokenUsage() {
        replies.add(new Reply(200, """
                {"candidates": [{"content": {"role": "model", "parts": [{"text": "resposta"}]},
                                 "finishReason": "STOP"}],
                 "usageMetadata": {"promptTokenCount": 120, "candidatesTokenCount": 8, "totalTokenCount": 128},
                 "modelVersion": "gemini-3.8-flash"}""", Duration.ZERO));

        ChatResponse response = chatClient.prompt().user("pergunta").call().chatResponse();

        assertThat(response.getResult().getOutput().getText()).isEqualTo("resposta");
        assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(120);
        assertThat(requests).hasValue(1);
    }

    /**
     * Saída estruturada nativa (plan §6.4): o JSON Schema vai pro Gemini como
     * {@code responseJsonSchema}, e não como texto no fim da mensagem (que é o
     * caminho de reserva, pra provedor sem suporte).
     */
    @Test
    void structuredOutputGoesAsNativeSchema() {
        replies.add(new Reply(200, """
                {"candidates": [{"content": {"role": "model", "parts": [{"text": "{\\"answer\\": \\"ok\\"}"}]},
                                 "finishReason": "STOP"}],
                 "modelVersion": "gemini-3.8-flash"}""", Duration.ZERO));

        Answer answer = chatClient.prompt().user("pergunta")
                .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                .call().entity(Answer.class);

        assertThat(answer).isEqualTo(new Answer("ok"));
        assertThat(requestBodies.getFirst())
                .contains("\"responseJsonSchema\"", "\"responseMimeType\":\"application/json\"")
                .doesNotContain("Your response should be in JSON format");
    }

    /** Espera longa: uma requisição só, e o erro sai com a espera do corpo. */
    @Test
    void longRateLimitIsOneRequest() throws IOException {
        replies.add(new Reply(429, fixture("rate-limit-per-minute.json"), Duration.ZERO));

        assertThatThrownBy(() -> chatClient.prompt().user("pergunta").call().content())
                .isInstanceOfSatisfying(ChatRateLimitedException.class,
                        limited -> assertThat(limited.getRetryAfter()).isEqualTo(Duration.ofSeconds(34)));
        assertThat(requests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    /** Espera curta: a repetição é a do advisor, uma só; nenhuma do SDK. */
    @Test
    void shortRateLimitIsTwoRequests() throws IOException {
        String shortLimit = fixture("rate-limit-per-minute.json").replace("\"34s\"", "\"2s\"");
        replies.add(new Reply(429, shortLimit, Duration.ZERO));
        replies.add(new Reply(429, shortLimit, Duration.ZERO));

        assertThatThrownBy(() -> chatClient.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatRateLimitedException.class);
        assertThat(requests).hasValue(2);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void serverErrorIsOneRequest() {
        replies.add(new Reply(503, """
                {"error": {"code": 503, "message": "The model is overloaded", "status": "UNAVAILABLE"}}""",
                Duration.ZERO));

        assertThatThrownBy(() -> chatClient.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatUnavailableException.class);
        assertThat(requests).hasValue(1);
    }

    @Test
    void noAnswerWithinTheTimeoutIsUnavailable() {
        replies.add(new Reply(200, "{}", TIMEOUT.multipliedBy(3)));
        long start = System.nanoTime();

        assertThatThrownBy(() -> chatClient.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatUnavailableException.class);
        // Desiste no timeout, sem esperar o servidor (que ainda segura o
        // desligamento dele até terminar de dormir).
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(TIMEOUT.multipliedBy(2));
        assertThat(requests).hasValue(1);
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("gemini/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record Reply(int status, String body, Duration delay) {
    }

    private record Answer(String answer) {
    }
}
