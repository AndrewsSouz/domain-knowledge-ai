package com.domainknowledge.evaluation.model;

import java.time.Duration;
import java.util.List;
import lombok.Builder;

/**
 * Resposta da API a uma pergunta, avulsa ({@code POST /v1/questions}) ou numa
 * conversa ({@code POST /v1/conversations/{id}/questions}).
 *
 * @param rewrittenQuestion a pergunta que a conversa buscou; nula na avulsa e
 *                          na primeira da conversa
 * @param elapsed           tempo da requisição que respondeu, sem as esperas
 *                          dos {@code 503} antes dela; preenchido pelo cliente,
 *                          não vem no JSON
 */
@Builder(toBuilder = true)
public record ApiAnswer(
        boolean answered,
        String answer,
        List<RetrievedChunk> sources,
        String rewrittenQuestion,
        Duration elapsed) {

    public ApiAnswer {
        sources = sources == null ? List.of() : List.copyOf(sources);
    }
}
