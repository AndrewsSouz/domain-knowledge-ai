package com.domainknowledge.evaluation.model;

import java.util.List;
import lombok.Builder;

/**
 * Uma pergunta do conjunto de avaliação (spec 007, RF10).
 *
 * @param id               identificador curto, único no conjunto; aparece no relatório
 * @param language         {@code pt} ou {@code en}
 * @param previousQuestion só na continuação: a pergunta que abre a conversa
 * @param expectedRules    as regras que respondem (a continuação, no caso dela), no
 *                         formato {@code 702.19} ou {@code 702.19b}; vazio nas que
 *                         não têm resposta
 */
@Builder
public record EvaluationQuestion(
        String id,
        QuestionCategory category,
        String language,
        String question,
        String previousQuestion,
        List<String> expectedRules) {

    public EvaluationQuestion {
        expectedRules = expectedRules == null ? List.of() : List.copyOf(expectedRules);
    }
}
