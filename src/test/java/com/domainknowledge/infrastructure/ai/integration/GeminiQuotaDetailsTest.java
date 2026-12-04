package com.domainknowledge.infrastructure.ai.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class GeminiQuotaDetailsTest {

    @Test
    void readsTheDetailsFromTheSdkMessage() {
        String message = """
                You exceeded your current quota.
                * Quota exceeded for metric: x, limit: 5
                Details: {"@type":"type.googleapis.com/google.rpc.Help","links":[]}
                texto livre que não é JSON
                {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]}
                {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7.2s"}""";

        List<GeminiErrorDetail> details = GeminiQuotaDetails.fromSdkMessage(message);

        assertThat(details).hasSize(3);
        assertThat(GeminiQuotaDetails.isDailyQuota(details)).isFalse();
        assertThat(GeminiQuotaDetails.retryDelay(details)).contains(Duration.ofSeconds(8));
    }

    @Test
    void messageWithoutDetailsHasNone() {
        assertThat(GeminiQuotaDetails.fromSdkMessage("Resource exhausted")).isEmpty();
        assertThat(GeminiQuotaDetails.fromSdkMessage(null)).isEmpty();
    }

    @Test
    void unreadableDelayIsUnknown() {
        List<GeminiErrorDetail> details = List.of(GeminiErrorDetail.builder()
                .type(GeminiQuotaDetails.RETRY_INFO).retryDelay("logo-s").build());

        assertThat(GeminiQuotaDetails.retryDelay(details)).isEmpty();
    }
}
