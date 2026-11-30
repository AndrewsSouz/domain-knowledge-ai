package com.domainknowledge.indexing.model;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import lombok.Builder;

/**
 * Trecho pronto pra gravar: texto, origem no documento e embedding.
 *
 * @param documentVersion versão do documento que gerou o trecho
 * @param index           posição do trecho no documento (0, 1, 2...)
 * @param pageStart       primeira página de onde o trecho veio; nula no DOCX
 * @param pageEnd         última página; nula no DOCX
 * @param embedding       vetor que representa o sentido do texto
 * @param embeddingModel  modelo que gerou o vetor
 */
@Builder
public record NewChunk(
        UUID documentId,
        int documentVersion,
        int index,
        String content,
        Integer pageStart,
        Integer pageEnd,
        float[] embedding,
        String embeddingModel) {

    /**
     * Id determinístico (UUID v3 de {@code documentId:version:index}): o mesmo
     * trecho tem sempre o mesmo id, então reprocessar não cria outro.
     */
    public UUID id() {
        return UUID.nameUUIDFromBytes("%s:%d:%d".formatted(documentId, documentVersion, index)
                .getBytes(StandardCharsets.UTF_8));
    }
}
