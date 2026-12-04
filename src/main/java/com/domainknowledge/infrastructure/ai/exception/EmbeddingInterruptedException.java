package com.domainknowledge.infrastructure.ai.exception;

/**
 * A thread foi interrompida no meio de uma espera (limite por minuto,
 * {@code 429}, provedor fora): a aplicação está desligando. Não é uma
 * {@link EmbeddingException} de propósito: o documento não falhou, só não
 * terminou, e deve ser processado de novo na próxima subida.
 */
public class EmbeddingInterruptedException extends RuntimeException {

    public EmbeddingInterruptedException(InterruptedException cause) {
        super("Geração de embeddings interrompida: a aplicação está desligando", cause);
    }
}
