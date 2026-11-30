package com.domainknowledge.indexing.model;

import lombok.Builder;

/**
 * Trecho do texto, ainda sem embedding.
 *
 * @param index     posição do trecho no documento (0, 1, 2...)
 * @param pageStart página onde o trecho começa; nula no DOCX
 * @param pageEnd   página onde o trecho termina; nula no DOCX
 */
@Builder
public record TextChunk(int index, String content, Integer pageStart, Integer pageEnd) {
}
