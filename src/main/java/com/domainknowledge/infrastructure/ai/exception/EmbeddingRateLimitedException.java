package com.domainknowledge.infrastructure.ai.exception;

import java.time.Duration;
import lombok.Getter;

/**
 * O provedor recusou o pedido pelo limite por minuto ({@code 429}). Passa
 * esperando: o {@code EmbeddingService} espera {@link #getRetryAfter()} e
 * repete o lote.
 */
@Getter
public class EmbeddingRateLimitedException extends EmbeddingException {

    /** Quanto o provedor mandou esperar antes de tentar de novo. */
    private final Duration retryAfter;

    public EmbeddingRateLimitedException(String message, Duration retryAfter) {
        super(message);
        this.retryAfter = retryAfter;
    }

    public EmbeddingRateLimitedException(String message, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.retryAfter = retryAfter;
    }
}
