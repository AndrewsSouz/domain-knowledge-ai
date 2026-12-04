package com.domainknowledge.infrastructure.ai.exception;

/**
 * Provedor fora do ar, com erro interno ({@code 5xx}) ou sem responder no
 * tempo. Costuma passar sozinho: o {@code EmbeddingService} repete algumas
 * vezes antes de desistir.
 */
public class EmbeddingUnavailableException extends EmbeddingException {

    public EmbeddingUnavailableException(String message) {
        super(message);
    }

    public EmbeddingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
