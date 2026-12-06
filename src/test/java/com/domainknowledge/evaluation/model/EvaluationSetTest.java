package com.domainknowledge.evaluation.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** O conjunto mede o que promete (spec 007, A9). */
class EvaluationSetTest {

    @Test
    void validSet() {
        EvaluationSet set = EvaluationSet.builder()
                .questions(List.of(
                        answerable("trample", List.of("702.19")),
                        question("cake", QuestionCategory.UNRELATED).build(),
                        question("trample-first-strike", QuestionCategory.FOLLOW_UP)
                                .previousQuestion("Como funciona o trample?")
                                .expectedRules(List.of("702.7", "510.4"))
                                .build()))
                .build();

        assertThat(set.problems()).isEmpty();
    }

    @Test
    void emptySet() {
        assertThat(EvaluationSet.builder().build().problems()).containsExactly("o conjunto não tem perguntas");
    }

    @Test
    void questionWithoutCategory() {
        EvaluationSet set = single(question("q1", null).build());

        assertThat(set.problems()).containsExactly("q1: sem categoria");
    }

    @Test
    void answerableAndFollowUpNeedAnExpectedRule() {
        EvaluationSet set = EvaluationSet.builder()
                .questions(List.of(
                        answerable("q1", List.of()),
                        question("q2", QuestionCategory.FOLLOW_UP).previousQuestion("Antes?").build()))
                .build();

        assertThat(set.problems()).containsExactly(
                "q1: ANSWERABLE sem regra esperada",
                "q2: FOLLOW_UP sem regra esperada");
    }

    @Test
    void questionWithoutAnswerHasNoExpectedRule() {
        EvaluationSet set = single(question("q1", QuestionCategory.SAME_SUBJECT).expectedRules(List.of("100.6")).build());

        assertThat(set.problems()).containsExactly("q1: SAME_SUBJECT não tem resposta, então não tem regra esperada");
    }

    @Test
    void ruleOutOfFormat() {
        EvaluationSet set = single(answerable("q1", List.of("702.19", "702", "702.19bc", "rule 702.19")));

        assertThat(set.problems()).containsExactly(
                "q1: regra fora do formato 702.19 ou 702.19b: 702",
                "q1: regra fora do formato 702.19 ou 702.19b: 702.19bc",
                "q1: regra fora do formato 702.19 ou 702.19b: rule 702.19");
    }

    @Test
    void previousQuestionOnlyInTheFollowUp() {
        EvaluationSet set = EvaluationSet.builder()
                .questions(List.of(
                        question("q1", QuestionCategory.FOLLOW_UP).expectedRules(List.of("702.7")).build(),
                        question("q2", QuestionCategory.UNRELATED).previousQuestion("Antes?").build()))
                .build();

        assertThat(set.problems()).containsExactly(
                "q1: continuação sem a pergunta que abre a conversa",
                "q2: só a continuação tem pergunta anterior");
    }

    @Test
    void idTextAndLanguage() {
        EvaluationSet set = EvaluationSet.builder()
                .questions(List.of(
                        question("q1", QuestionCategory.UNRELATED).build(),
                        question("q1", QuestionCategory.UNRELATED).build(),
                        question(null, QuestionCategory.UNRELATED).build(),
                        question("q4", QuestionCategory.UNRELATED).question(" ").language("es").build()))
                .build();

        assertThat(set.problems()).containsExactly(
                "q1: id repetido",
                "pergunta 3: sem id",
                "q4: sem o texto da pergunta",
                "q4: idioma tem que ser pt ou en");
    }

    private static EvaluationSet single(EvaluationQuestion question) {
        return EvaluationSet.builder().questions(List.of(question)).build();
    }

    private static EvaluationQuestion answerable(String id, List<String> rules) {
        return question(id, QuestionCategory.ANSWERABLE).expectedRules(rules).build();
    }

    private static EvaluationQuestion.EvaluationQuestionBuilder question(String id, QuestionCategory category) {
        return EvaluationQuestion.builder()
                .id(id)
                .category(category)
                .language("pt")
                .question("Pergunta?");
    }
}
