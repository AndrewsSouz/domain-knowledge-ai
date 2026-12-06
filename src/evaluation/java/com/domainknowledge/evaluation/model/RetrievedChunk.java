package com.domainknowledge.evaluation.model;

import lombok.Builder;

/**
 * Trecho que a API devolveu: um resultado da busca ({@code POST /v1/search})
 * ou uma fonte da resposta. Só os campos que a avaliação usa; o resto do JSON
 * é ignorado.
 *
 * @param score similaridade de cosseno com a pergunta buscada
 */
@Builder
public record RetrievedChunk(String documentTitle, int chunkIndex, String content, double score) {
}
