package com.domainknowledge.query.model;

import java.util.UUID;
import lombok.Builder;

/**
 * Trecho citado pelo LLM na resposta (spec 003, RF6).
 *
 * @param number o número com que o trecho foi ao prompt, o mesmo do
 *               {@code [n]} no texto da resposta
 * @param score  similaridade de cosseno com a pergunta, de 0 a 1
 */
@Builder
public record AnswerSource(
        int number,
        UUID documentId,
        String documentTitle,
        int chunkIndex,
        Integer pageStart,
        Integer pageEnd,
        double score,
        String content) {
}
