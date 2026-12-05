package com.domainknowledge.infrastructure.ai.translator;

import com.domainknowledge.infrastructure.ai.model.GeminiErrorDetail;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Detalhes do erro do Gemini (cota do dia, espera, chave inválida) lidos da
 * mensagem do SDK (spec 002, RF7; spec 003, RF7).
 */
class GeminiErrorReaderTest {

    @Test
    void readsTheDetailsFromTheSdkMessage() {
        String message = """
                You exceeded your current quota.
                * Quota exceeded for metric: x, limit: 5
                Details: {"@type":"type.googleapis.com/google.rpc.Help","links":[]}
                texto livre que não é JSON
                {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]}
                {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7.2s"}""";

        List<GeminiErrorDetail> details = GeminiErrorReader.fromSdkMessage(message);

        assertThat(details).hasSize(3);
        assertThat(GeminiErrorReader.isDailyQuota(details)).isFalse();
        assertThat(GeminiErrorReader.retryDelay(details)).contains(Duration.ofSeconds(8));
    }

    @Test
    void messageWithoutDetailsHasNone() {
        assertThat(GeminiErrorReader.fromSdkMessage("Resource exhausted")).isEmpty();
        assertThat(GeminiErrorReader.fromSdkMessage(null)).isEmpty();
    }

    @Test
    void unreadableDelayIsUnknown() {
        List<GeminiErrorDetail> details = List.of(GeminiErrorDetail.builder()
                .type(GeminiErrorReader.RETRY_INFO).retryDelay("logo-s").build());

        assertThat(GeminiErrorReader.retryDelay(details)).isEmpty();
    }
}
