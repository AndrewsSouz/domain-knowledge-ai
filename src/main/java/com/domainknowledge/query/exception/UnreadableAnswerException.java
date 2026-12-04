package com.domainknowledge.query.exception;

/**
 * O LLM respondeu, mas fora do formato pedido (spec 003, RF7): JSON
 * inválido ou resposta vazia. Vira {@code 502}: o provedor respondeu, só que
 * não o que foi pedido.
 */
public class UnreadableAnswerException extends RuntimeException {

    public UnreadableAnswerException(String message) {
        super(message);
    }

    public UnreadableAnswerException(String message, Throwable cause) {
        super(message, cause);
    }
}
