package com.domainknowledge.chat.model;

import com.domainknowledge.retrieval.model.SearchRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Pergunta pro LLM responder com os documentos (spec 003, RF1). As mesmas
 * regras da busca.
 *
 * @param question pergunta em linguagem natural
 * @param topK     quantos trechos buscar antes do limiar; ausente vale o
 *                 padrão de {@code retrieval.default-top-k}
 */
@Builder
public record QuestionRequest(
        @NotBlank(message = "A pergunta (question) não pode ficar vazia")
        @Size(max = SearchRequest.MAX_QUERY_LENGTH,
                message = "A pergunta (question) passa do limite de " + SearchRequest.MAX_QUERY_LENGTH + " caracteres")
        String question,
        Integer topK) {
}
