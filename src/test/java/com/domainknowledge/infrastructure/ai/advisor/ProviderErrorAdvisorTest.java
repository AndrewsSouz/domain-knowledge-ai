package com.domainknowledge.infrastructure.ai.advisor;

import com.domainknowledge.infrastructure.ai.exception.ChatQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.ChatRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.ChatUnavailableException;
import com.domainknowledge.infrastructure.ai.translator.GeminiChatErrorTranslator;
import com.domainknowledge.infrastructure.ai.translator.GenericChatErrorTranslator;
import com.domainknowledge.shared.service.Sleeper;
import com.domainknowledge.support.GeminiSdkErrors;
import com.domainknowledge.support.ScriptedChatModel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 003, A6 (repetição): o advisor num {@code ChatClient} de verdade, sobre
 * o LLM roteirizado, com os erros do Gemini montados pelo SDK e um
 * {@link Sleeper} que só anota as esperas.
 */
class ProviderErrorAdvisorTest {

    private static final Duration DEFAULT_RETRY_AFTER = Duration.ofSeconds(60);
    private static final Duration MAX_WAIT = Duration.ofSeconds(5);
    private static final String ANSWER = "resposta";

    private final ScriptedChatModel model = new ScriptedChatModel();
    private final List<Duration> sleeps = new ArrayList<>();
    private final Sleeper sleeper = sleeps::add;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void shortLimitWaitsAndTriesOnceMore() {
        model.failNext(perMinute("2s"));
        model.answerNext(ANSWER);

        assertThat(ask(sleeper)).isEqualTo(ANSWER);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        assertThat(model.prompts()).hasSize(2);
        // A repetição manda o mesmo prompt.
        assertThat(model.prompts().get(1).getContents()).isEqualTo(model.prompts().get(0).getContents());
        // Respondeu na segunda: não é recusa (spec 007, RF5).
        assertThat(meters.find("dka.llm.provider.refusals").counter()).isNull();
    }

    @Test
    void longLimitFailsWithoutWaiting() {
        model.failNext(GeminiSdkErrors.fromFixture(429, "Too Many Requests", "rate-limit-per-minute.json"));

        assertThatThrownBy(() -> ask(sleeper))
                .isInstanceOfSatisfying(ChatRateLimitedException.class,
                        limited -> assertThat(limited.getRetryAfter()).isEqualTo(Duration.ofSeconds(34)));
        assertThat(sleeps).isEmpty();
        assertThat(model.prompts()).hasSize(1);
    }

    @Test
    void limitTwiceGivesUpAfterTheSecond() {
        model.failNext(perMinute("2s"), perMinute("3s"));

        assertThatThrownBy(() -> ask(sleeper)).isInstanceOf(ChatRateLimitedException.class);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2));
        assertThat(model.prompts()).hasSize(2);
        assertThat(refusals("rate.limit")).isEqualTo(1);
    }

    @Test
    void dailyQuotaIsNotRetried() {
        model.failNext(GeminiSdkErrors.fromFixture(429, "Too Many Requests", "quota-per-day.json"));

        assertThatThrownBy(() -> ask(sleeper)).isInstanceOf(ChatQuotaExhaustedException.class);
        assertThat(model.prompts()).hasSize(1);
        assertThat(refusals("quota")).isEqualTo(1);
    }

    @Test
    void providerDownIsNotRetried() {
        model.failNext(GeminiSdkErrors.fromBody(503, "Service Unavailable", """
                {"error": {"code": 503, "message": "The model is overloaded", "status": "UNAVAILABLE"}}"""));

        assertThatThrownBy(() -> ask(sleeper)).isInstanceOf(ChatUnavailableException.class);
        assertThat(model.prompts()).hasSize(1);
        assertThat(refusals("unavailable")).isEqualTo(1);
    }

    /** Erro que nenhum tradutor conhece cai no genérico. */
    @Test
    void unknownErrorIsUnavailable() {
        model.failNext(new IllegalStateException("provedor desconhecido"));

        assertThatThrownBy(() -> ask(sleeper)).isInstanceOf(ChatUnavailableException.class);
    }

    @Test
    void shutdownDuringTheWaitIsUnavailable() {
        model.failNext(perMinute("2s"));
        Sleeper closing = duration -> {
            throw new InterruptedException("A aplicação está desligando");
        };

        assertThatThrownBy(() -> ask(closing)).isInstanceOf(ChatUnavailableException.class);
        assertThat(model.prompts()).hasSize(1);
    }

    private double refusals(String reason) {
        return meters.get("dka.llm.provider.refusals").tag("reason", reason).counter().count();
    }

    private String ask(Sleeper sleeper) {
        ProviderErrorAdvisor advisor = ProviderErrorAdvisor.builder()
                .translators(List.of(new GeminiChatErrorTranslator(DEFAULT_RETRY_AFTER)))
                .fallback(new GenericChatErrorTranslator(DEFAULT_RETRY_AFTER))
                .sleeper(sleeper)
                .maxRateLimitWait(MAX_WAIT)
                .meters(meters)
                .build();
        ChatClient client = ChatClient.builder(model).defaultAdvisors(advisor).build();
        return client.prompt().user("pergunta").call().content();
    }

    private static RuntimeException perMinute(String retryDelay) {
        return GeminiSdkErrors.fromBody(429, "Too Many Requests", """
                {"error": {"code": 429, "message": "Resource exhausted", "status": "RESOURCE_EXHAUSTED",
                 "details": [
                   {"@type": "type.googleapis.com/google.rpc.QuotaFailure",
                    "violations": [{"quotaId": "GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]},
                   {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "%s"}]}}"""
                .formatted(retryDelay));
    }
}
