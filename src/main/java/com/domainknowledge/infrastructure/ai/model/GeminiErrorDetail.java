package com.domainknowledge.infrastructure.ai.model;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import lombok.Builder;

/**
 * Um item de {@code details} do erro padrão das APIs do Google
 * ({@code google.rpc.Status}). Cada tipo usa só alguns campos: o
 * {@code QuotaFailure} traz as cotas estouradas, o {@code RetryInfo} quanto
 * esperar, o {@code ErrorInfo} o motivo.
 */
@Builder
public record GeminiErrorDetail(
        @JsonProperty("@type") String type,
        String reason,
        List<Violation> violations,
        String retryDelay) {

    @Builder
    public record Violation(String quotaId) {
    }
}
