package com.domainknowledge.infrastructure.ai.exception;

/**
 * Falha ao gerar embeddings. Esconde do resto da aplicação o erro do
 * provedor (HTTP, JSON, SDK): cada filha diz o que aconteceu e o que fazer
 * (plan 002 §6.4).
 *
 * <p>Na indexação, nenhuma é repetida pelo Kafka: o {@code EmbeddingService}
 * já esperou e repetiu o que valia a pena, e reprocessar o documento inteiro
 * gastaria a cota de novo em todos os lotes.
 */
public abstract class EmbeddingException extends RuntimeException {

    protected EmbeddingException(String message) {
        super(message);
    }

    protected EmbeddingException(String message, Throwable cause) {
        super(message, cause);
    }
}
