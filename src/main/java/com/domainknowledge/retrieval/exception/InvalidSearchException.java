package com.domainknowledge.retrieval.exception;

/** Pedido de busca fora do que a configuração aceita (o {@code topK}, por exemplo). */
public class InvalidSearchException extends RuntimeException {

    public InvalidSearchException(String message) {
        super(message);
    }
}
