package com.domainknowledge.infrastructure.ai.exception;

/**
 * Acabou a cota do dia do provedor (spec 002, RF7). Esperar minutos não
 * resolve: o documento vai pra {@code FAILED} na hora, com esta mensagem.
 */
public class EmbeddingQuotaExhaustedException extends EmbeddingException {

    public EmbeddingQuotaExhaustedException() {
        super("Cota diária do provedor de embedding esgotada; reprocesse o documento amanhã");
    }
}
