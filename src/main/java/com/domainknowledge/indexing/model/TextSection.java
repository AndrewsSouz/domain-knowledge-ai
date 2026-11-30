package com.domainknowledge.indexing.model;

import lombok.Builder;

/**
 * Pedaço do texto extraído de um documento: uma página do PDF, ou o DOCX
 * inteiro (que não tem página).
 *
 * @param page número da página (a partir de 1); nulo no DOCX
 * @param text texto, com parágrafos separados por uma linha em branco
 */
@Builder
public record TextSection(Integer page, String text) {
}
