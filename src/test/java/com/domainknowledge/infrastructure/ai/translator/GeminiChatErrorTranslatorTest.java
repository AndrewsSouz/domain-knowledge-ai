package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.support.GeminiSdkErrors;
import com.google.genai.errors.GenAiIOException;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import static org.assertj.core.api.Assertions.assertThat;

/** Spec 003, A6: os erros do Gemini, como o SDK do Google entrega. */
@ExtendWith(OutputCaptureExtension.class)
class GeminiChatErrorTranslatorTest {

    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);

    private final GeminiChatErrorTranslator translator = new GeminiChatErrorTranslator(DEFAULT_RETRY_AFTER);

    @Test
    void perMinuteLimitWaitsWhatTheProviderSaid() {
        RuntimeException error = GeminiSdkErrors.fromFixture(429, "Too Many Requests", "rate-limit-per-minute.json");

        ChatException translated = translator.translate(error).orElseThrow();

        assertThat(translated).isInstanceOf(ChatRateLimitedException.class).hasCause(error);
        assertThat(((ChatRateLimitedException) translated).getRetryAfter()).isEqualTo(Duration.ofSeconds(34));
    }

    @Test
    void dailyQuotaIsNotAWait() {
        RuntimeException error = GeminiSdkErrors.fromFixture(429, "Too Many Requests", "quota-per-day.json");

        assertThat(translator.translate(error)).get().isInstanceOf(ChatQuotaExhaustedException.class);
    }

    @Test
    void limitWithoutRetryInfoWaitsTheDefault() {
        RuntimeException error = GeminiSdkErrors.fromBody(429, "Too Many Requests", """
                {"error": {"code": 429, "message": "Resource exhausted", "status": "RESOURCE_EXHAUSTED"}}""");

        ChatException translated = translator.translate(error).orElseThrow();

        assertThat(((ChatRateLimitedException) translated).getRetryAfter()).isEqualTo(DEFAULT_RETRY_AFTER);
    }

    /** O status em texto vem vazio no HTTP/2: o log leva a mensagem do provedor. */
    @Test
    void serverErrorIsUnavailable(CapturedOutput output) {
        RuntimeException error = GeminiSdkErrors.fromBody(503, "", """
                {"error": {"code": 503, "message": "This model is currently experiencing high demand.",
                 "status": "UNAVAILABLE"}}""");

        assertThat(translator.translate(error)).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("Gemini respondeu 503: This model is currently experiencing high demand.");
    }

    @Test
    void timeoutIsUnavailable(CapturedOutput output) {
        RuntimeException error = new RuntimeException("Failed to generate content",
                new GenAiIOException("Failed to execute HTTP request", new SocketTimeoutException("timeout")));

        assertThat(translator.translate(error)).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("Gemini não respondeu: java.net.SocketTimeoutException: timeout");
    }

    /** Chave inválida é configuração da aplicação: indisponível pro cliente, motivo no log. */
    @Test
    void invalidKeyIsUnavailableAndLogged(CapturedOutput output) {
        RuntimeException error = GeminiSdkErrors.fromFixture(400, "Bad Request", "invalid-api-key.json");

        assertThat(translator.translate(error)).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("ERROR", "Chave da API do Gemini inválida");
    }

    @Test
    void errorFromAnotherProviderIsNotTranslated() {
        assertThat(translator.translate(new IllegalStateException("outro provedor", new IOException()))).isEmpty();
    }
}
