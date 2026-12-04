package com.domainknowledge.query.model;

import java.util.List;
import lombok.Builder;

/**
 * Resposta da pergunta (spec 003, RF4 e RF6).
 *
 * @param answered falso quando os documentos não têm a resposta: nenhum
 *                 trecho passou do limiar, ou o LLM disse que os trechos não
 *                 respondem
 * @param answer   o texto, com as citações {@code [n]}; sem resposta, a
 *                 mensagem fixa {@link #NOT_FOUND}
 * @param sources  os trechos citados, na ordem em que o LLM citou
 */
@Builder
public record QuestionResult(boolean answered, String answer, List<AnswerSource> sources) {

    public static final String NOT_FOUND = "Não encontrei essa informação nos documentos.";

    public static QuestionResult notFound() {
        return QuestionResult.builder().answered(false).answer(NOT_FOUND).sources(List.of()).build();
    }
}
