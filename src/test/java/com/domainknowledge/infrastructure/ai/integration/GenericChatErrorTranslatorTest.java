package com.domainknowledge.infrastructure.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

/** Spec 003, RNF6: provedor sem tradutor próprio. */
class GenericChatErrorTranslatorTest {

    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);

    private final GenericChatErrorTranslator translator = new GenericChatErrorTranslator(DEFAULT_RETRY_AFTER);

    @Test
    void httpLimitUsesTheRetryAfterHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "7");

        assertThat(translator.translate(new RuntimeException(tooManyRequests(headers))))
                .isInstanceOfSatisfying(ChatRateLimitedException.class,
                        limited -> assertThat(limited.getRetryAfter()).isEqualTo(Duration.ofSeconds(7)));
    }

    @Test
    void httpLimitWithoutHeaderWaitsTheDefault() {
        assertThat(translator.translate(tooManyRequests(new HttpHeaders())))
                .isInstanceOfSatisfying(ChatRateLimitedException.class,
                        limited -> assertThat(limited.getRetryAfter()).isEqualTo(DEFAULT_RETRY_AFTER));
    }

    /** O tratador de erro HTTP do Spring AI lança {@code "429 - corpo"}, sem os headers. */
    @Test
    void springAiLimitWaitsTheDefault() {
        assertThat(translator.translate(new NonTransientAiException("429 - {\"error\": \"rate limit\"}")))
                .isInstanceOf(ChatRateLimitedException.class);
    }

    @Test
    void anythingElseIsUnavailable() {
        assertThat(translator.translate(new TransientAiException("500 - erro interno")))
                .isInstanceOf(ChatUnavailableException.class);
        assertThat(translator.translate(new ResourceAccessException("timeout")))
                .isInstanceOf(ChatUnavailableException.class);
        assertThat(translator.translate(new IllegalStateException("?")))
                .isInstanceOf(ChatUnavailableException.class);
    }

    private static HttpClientErrorException tooManyRequests(HttpHeaders headers) {
        return HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", headers,
                new byte[0], StandardCharsets.UTF_8);
    }
}
