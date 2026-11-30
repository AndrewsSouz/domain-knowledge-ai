package com.domainknowledge.indexing.model;

import java.util.UUID;
import lombok.Builder;

/**
 * Trecho achado pela busca semântica.
 *
 * @param score similaridade de cosseno com a pergunta: 1 = mesmo sentido,
 *              0 = sem relação
 */
@Builder
public record SimilarChunk(
        UUID documentId,
        String documentTitle,
        int chunkIndex,
        String content,
        Integer pageStart,
        Integer pageEnd,
        double score) {
}
