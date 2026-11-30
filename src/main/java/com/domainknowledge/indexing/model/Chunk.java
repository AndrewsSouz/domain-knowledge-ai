package com.domainknowledge.indexing.model;

import lombok.Builder;

/**
 * Trecho gravado, sem o vetor (que só serve pra busca).
 *
 * @param index     posição do trecho no documento (0, 1, 2...)
 * @param pageStart primeira página de onde o trecho veio; nula no DOCX
 * @param pageEnd   última página; nula no DOCX
 */
@Builder
public record Chunk(int index, String content, Integer pageStart, Integer pageEnd) {
}
