package com.domainknowledge.retrieval.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Pedido de busca semântica (spec 002, RF10).
 *
 * @param query pergunta ou texto em linguagem natural
 * @param topK  quantos trechos devolver (os <i>k</i> mais parecidos); ausente
 *              vale o padrão de {@code retrieval.default-top-k}
 */
@Builder
public record SearchRequest(
        @NotBlank(message = "A pergunta (query) não pode ficar vazia")
        @Size(max = SearchRequest.MAX_QUERY_LENGTH,
                message = "A pergunta (query) passa do limite de " + SearchRequest.MAX_QUERY_LENGTH + " caracteres")
        String query,
        Integer topK) {

    /** Pergunta, não documento: bem abaixo do limite do modelo de embedding (8.192 tokens). */
    public static final int MAX_QUERY_LENGTH = 2000;
}
