package com.domainknowledge.indexing.model;

import lombok.Builder;

/**
 * Trecho do texto de um documento, sem o vetor (que só serve pra busca). É o
 * que sai da divisão em trechos e o que volta na leitura dos trechos
 * gravados, inclusive na API: não tem nada interno pra esconder.
 *
 * @param index     posição do trecho no documento (0, 1, 2...)
 * @param pageStart página onde o trecho começa; nula no DOCX
 * @param pageEnd   página onde o trecho termina; nula no DOCX
 */
@Builder
public record Chunk(int index, String content, Integer pageStart, Integer pageEnd) {
}
