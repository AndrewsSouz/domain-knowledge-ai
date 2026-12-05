package com.domainknowledge.infrastructure.ai.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.infrastructure.ai.converter.PortableOutputConverter;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.shared.service.Sleeper;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.model.chat.client.autoconfigure.ChatClientAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiChatAutoConfiguration;
import org.springframework.ai.model.tool.autoconfigure.ToolCallingAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * O Groq como a aplicação o monta (plan 003 §6.5): o autoconfig de verdade
 * da OpenAI, só com as propriedades da aplicação, apontado pra um servidor HTTP
 * local que faz o papel da API compatível. Conta as requisições (spec 003,
 * A6): prova o {@code max-retries: 0} (o padrão do Spring AI repetiria 3
 * vezes) e que o schema vai como {@code json_schema} estrito.
 */
class OpenAiCompatibleChatClientTest {

    private static final String RATE_LIMIT_PER_MINUTE = """
            {"error": {"message": "Rate limit reached for model `openai/gpt-oss-120b` on requests per minute \
            (RPM): Limit 30, Used 30, Requested 1. Please try again in 2s.",
             "type": "requests", "code": "rate_limit_exceeded"}}""";

    private final Queue<Reply> replies = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final List<String> requestBodies = new CopyOnWriteArrayList<>();
    private final List<Duration> sleeps = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private ApplicationContextRunner runner;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            Reply reply = replies.poll();
            if (reply == null) {
                reply = new Reply(500, "{}", Map.of(), Duration.ZERO);
            }
            sleep(reply.delay());
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            reply.headers().forEach(exchange.getResponseHeaders()::set);
            exchange.sendResponseHeaders(reply.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            } catch (IOException clientGaveUp) {
                // O cliente desistiu pelo timeout.
            }
        });
        server.start();

        Sleeper sleeper = sleeps::add;
        runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        OpenAiChatAutoConfiguration.class,
                        ToolCallingAutoConfiguration.class,
                        ChatClientAutoConfiguration.class))
                .withUserConfiguration(
                        ChatConfiguration.class, OpenAiChatConfiguration.class, GeminiChatConfiguration.class)
                .withBean(ChatProperties.class, () -> ChatProperties.builder()
                        .timeout(Duration.ofSeconds(1))
                        .maxRateLimitWait(Duration.ofSeconds(5))
                        .defaultRetryAfter(Duration.ofSeconds(60))
                        .build())
                .withBean(Sleeper.class, () -> sleeper)
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .withPropertyValues(
                        "spring.ai.model.chat=openai",
                        "spring.ai.openai.api-key=test-key",
                        "spring.ai.openai.base-url=http://localhost:%d/v1".formatted(server.getAddress().getPort()),
                        "spring.ai.openai.timeout=1s",
                        "spring.ai.openai.max-retries=0",
                        "spring.ai.openai.chat.model=openai/gpt-oss-120b",
                        "spring.ai.openai.chat.temperature=0.2",
                        "spring.ai.openai.chat.reasoning-effort=low");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void answerArrivesWithTokenUsage() {
        replies.add(ok("resposta"));

        withChatClient(chat -> {
            ChatResponse response = chat.prompt().user("pergunta").call().chatResponse();

            assertThat(response.getResult().getOutput().getText()).isEqualTo("resposta");
            assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(120);
        });
        assertThat(requests).hasValue(1);
        assertThat(requestBodies.getFirst()).contains("\"model\":\"openai/gpt-oss-120b\"",
                "\"reasoning_effort\":\"low\"");
    }

    /** Saída estruturada nativa: {@code json_schema} estrito, nada de instrução no texto. */
    @Test
    void structuredOutputGoesAsStrictJsonSchema() {
        replies.add(ok("{\\\"answer\\\": \\\"ok\\\"}"));

        withChatClient(chat -> assertThat(chat.prompt().user("pergunta")
                .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                .call().entity(Answer.class)).isEqualTo(new Answer("ok")));

        assertThat(requestBodies.getFirst())
                .contains("\"response_format\"", "\"type\":\"json_schema\"", "\"strict\":true")
                .doesNotContain("Your response should be in JSON format");
    }

    /**
     * Resposta com lista de números, como o {@code LlmAnswer}: o schema vai
     * sem {@code format} no inteiro. O Groq recusa o pedido ({@code 400}
     * "'format' is only allowed when type is 'string'") se for.
     */
    @Test
    void strictSchemaHasNoNumberFormat() {
        replies.add(ok("{\\\"citations\\\": [2]}"));

        withChatClient(chat -> assertThat(chat.prompt().user("pergunta")
                .advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
                .call().entity(new PortableOutputConverter<>(Cited.class)))
                .isEqualTo(new Cited(List.of(2))));

        assertThat(requestBodies.getFirst()).contains("\"strict\":true", "\"integer\"")
                .doesNotContain("\"format\"");
    }

    /** Espera longa: uma requisição só, e o erro sai com a espera do header. */
    @Test
    void longRateLimitIsOneRequest() {
        replies.add(new Reply(429, RATE_LIMIT_PER_MINUTE, Map.of("retry-after", "34"), Duration.ZERO));

        withChatClient(chat -> assertThatThrownBy(() -> chat.prompt().user("pergunta").call().content())
                .isInstanceOfSatisfying(ChatRateLimitedException.class,
                        limited -> assertThat(limited.getRetryAfter()).isEqualTo(Duration.ofSeconds(34))));
        assertThat(requests).hasValue(1);
        assertThat(sleeps).isEmpty();
    }

    /** Espera curta: a repetição é a do advisor, uma só; nenhuma do SDK. */
    @Test
    void shortRateLimitIsTwoRequests() {
        replies.add(new Reply(429, RATE_LIMIT_PER_MINUTE, Map.of("retry-after", "2"), Duration.ZERO));
        replies.add(new Reply(429, RATE_LIMIT_PER_MINUTE, Map.of("retry-after", "2"), Duration.ZERO));

        withChatClient(chat -> assertThatThrownBy(() -> chat.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatRateLimitedException.class));
        assertThat(requests).hasValue(2);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void dailyLimitIsQuotaAndOneRequest() {
        replies.add(new Reply(429, """
                {"error": {"message": "Rate limit reached for model `openai/gpt-oss-120b` on requests per day \
                (RPD): Limit 1000, Used 1000, Requested 1.", "type": "requests", "code": "rate_limit_exceeded"}}""",
                Map.of("retry-after", "4000"), Duration.ZERO));

        withChatClient(chat -> assertThatThrownBy(() -> chat.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatQuotaExhaustedException.class));
        assertThat(requests).hasValue(1);
    }

    @Test
    void serverErrorIsOneRequest() {
        replies.add(new Reply(503, """
                {"error": {"message": "Service unavailable", "type": "internal_server_error"}}""",
                Map.of(), Duration.ZERO));

        withChatClient(chat -> assertThatThrownBy(() -> chat.prompt().user("pergunta").call().content())
                .isInstanceOf(ChatUnavailableException.class));
        assertThat(requests).hasValue(1);
    }

    @Test
    void noAnswerWithinTheTimeoutIsUnavailable() {
        replies.add(new Reply(200, "{}", Map.of(), Duration.ofSeconds(3)));

        withChatClient(chat -> {
            long start = System.nanoTime();
            assertThatThrownBy(() -> chat.prompt().user("pergunta").call().content())
                    .isInstanceOf(ChatUnavailableException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        });
        assertThat(requests).hasValue(1);
    }

    private void withChatClient(Consumer<ChatClient> test) {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            test.accept(context.getBean(ChatClient.class));
        });
    }

    private static Reply ok(String content) {
        return new Reply(200, """
                {"id": "chatcmpl-1", "object": "chat.completion", "created": 1764900000,
                 "model": "openai/gpt-oss-120b",
                 "choices": [{"index": 0, "finish_reason": "stop", "logprobs": null,
                              "message": {"role": "assistant", "content": "%s", "refusal": null}}],
                 "usage": {"prompt_tokens": 120, "completion_tokens": 8, "total_tokens": 128}}"""
                .formatted(content), Map.of(), Duration.ZERO);
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record Reply(int status, String body, Map<String, String> headers, Duration delay) {
    }

    private record Cited(List<Integer> citations) {
    }

    private record Answer(String answer) {
    }
}
