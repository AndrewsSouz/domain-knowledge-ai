package com.domainknowledge.infrastructure.ai.exception;

import java.time.Duration;
import lombok.Getter;

/**
 * O provedor do LLM recusou a pergunta pelo limite por minuto
 * ({@code 429}). Com espera curta, o advisor espera e tenta uma vez de novo;
 * com espera longa, vira {@code 503} com {@code Retry-After}.
 */
@Getter
public class ChatRateLimitedException extends ChatException {

    /** Quanto o provedor mandou esperar antes de tentar de novo. */
    private final Duration retryAfter;

    public ChatRateLimitedException(Duration retryAfter, Throwable cause) {
        super("O provedor do LLM está no limite por minuto", cause);
        this.retryAfter = retryAfter;
    }
}
