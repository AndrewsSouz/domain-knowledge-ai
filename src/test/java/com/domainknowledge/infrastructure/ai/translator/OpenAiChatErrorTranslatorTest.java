package com.domainknowledge.infrastructure.ai.translator;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.exception.ChatException;
import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.openai.core.http.Headers;
import com.openai.errors.InternalServerException;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.RateLimitException;
import com.openai.errors.UnauthorizedException;
import com.openai.models.ErrorObject;
import java.io.InterruptedIOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Spec 003, A6: os erros do SDK da OpenAI (Groq), montados pelos builders do
 * próprio SDK. As mensagens do Groq seguem o formato da documentação dele.
 */
@ExtendWith(OutputCaptureExtension.class)
class OpenAiChatErrorTranslatorTest {

    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);

    private final OpenAiChatErrorTranslator translator = new OpenAiChatErrorTranslator(DEFAULT_RETRY_AFTER);

    @Test
    void perMinuteLimitWaitsTheRetryAfterHeader() {
        RateLimitException error = rateLimited(Headers.builder().put("retry-after", "7").build(),
                "rate_limit_exceeded", "Rate limit reached for model `openai/gpt-oss-120b` on requests per minute "
                        + "(RPM): Limit 30, Used 30, Requested 1. Please try again in 6.5s.");

        assertThat(limited(error).getRetryAfter()).isEqualTo(Duration.ofSeconds(7));
    }

    @Test
    void retryAfterMsIsMorePrecise() {
        RateLimitException error = rateLimited(Headers.builder()
                .put("Retry-After", "2").put("retry-after-ms", "1250").build(), "rate_limit_exceeded", "limite");

        assertThat(limited(error).getRetryAfter()).isEqualTo(Duration.ofMillis(1250));
    }

    @Test
    void limitWithoutHeaderWaitsTheDefault() {
        RateLimitException error = rateLimited(Headers.builder().build(), "rate_limit_exceeded", "limite");

        assertThat(limited(error).getRetryAfter()).isEqualTo(DEFAULT_RETRY_AFTER);
    }

    /** Groq: "requests per day (RPD)" ou "tokens per day (TPD)" na mensagem. */
    @Test
    void groqDailyLimitIsQuota() {
        RateLimitException error = rateLimited(Headers.builder().put("retry-after", "5000").build(),
                "rate_limit_exceeded", "Rate limit reached for model `openai/gpt-oss-120b` on requests per day "
                        + "(RPD): Limit 1000, Used 1000, Requested 1. Please try again in 1h23m.");

        assertThat(translator.translate(error)).get().isInstanceOf(ChatQuotaExhaustedException.class);
    }

    /** OpenAI: o crédito acabou. */
    @Test
    void openAiInsufficientQuotaIsQuota() {
        RateLimitException error = rateLimited(Headers.builder().build(), "insufficient_quota",
                "You exceeded your current quota, please check your plan and billing details.");

        assertThat(translator.translate(error)).get().isInstanceOf(ChatQuotaExhaustedException.class);
    }

    @Test
    void serverErrorIsUnavailable(CapturedOutput output) {
        InternalServerException error = InternalServerException.builder()
                .statusCode(503).headers(Headers.builder().build())
                .error(error("server_error", "Service unavailable: over capacity"))
                .build();

        assertThat(translator.translate(new RuntimeException(error))).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("Provedor do LLM respondeu");
    }

    @Test
    void timeoutIsUnavailable(CapturedOutput output) {
        OpenAIIoException error = new OpenAIIoException("Request failed", new InterruptedIOException("timeout"));

        assertThat(translator.translate(error)).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("não respondeu: java.io.InterruptedIOException: timeout");
    }

    @Test
    void invalidKeyIsUnavailableAndLogged(CapturedOutput output) {
        UnauthorizedException error = UnauthorizedException.builder()
                .headers(Headers.builder().build())
                .error(error("invalid_api_key", "Invalid API Key"))
                .build();

        assertThat(translator.translate(error)).get().isInstanceOf(ChatUnavailableException.class);
        assertThat(output).contains("ERROR", "Invalid API Key");
    }

    @Test
    void errorFromAnotherProviderIsNotTranslated() {
        assertThat(translator.translate(new IllegalStateException("outro provedor"))).isEmpty();
    }

    private ChatRateLimitedException limited(Throwable error) {
        ChatException translated = translator.translate(error).orElseThrow();
        assertThat(translated).isInstanceOf(ChatRateLimitedException.class).hasCause(error);
        return (ChatRateLimitedException) translated;
    }

    private static RateLimitException rateLimited(Headers headers, String code, String message) {
        return RateLimitException.builder().headers(headers).error(error(code, message)).build();
    }

    private static ErrorObject error(String code, String message) {
        return ErrorObject.builder().code(code).message(message).param((String) null).type("requests").build();
    }
}
