package com.domainknowledge.evaluation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.evaluation.exception.InvalidEvaluationSetException;
import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.EvaluationSet;
import com.domainknowledge.evaluation.model.QuestionCategory;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Leitura do conjunto de avaliação (spec 007, A9). */
class EvaluationSetReaderTest {

    private final EvaluationSetReader reader = new EvaluationSetReader();

    /** O conjunto versionado é válido e tem a composição do plan §1.7. */
    @Test
    void versionedSetIsValid() {
        EvaluationSet set = reader.read(EvaluationSetReader.DEFAULT_RESOURCE);

        Map<QuestionCategory, Long> byCategory = set.questions().stream()
                .collect(Collectors.groupingBy(EvaluationQuestion::category, Collectors.counting()));
        assertThat(byCategory).containsExactlyInAnyOrderEntriesOf(Map.of(
                QuestionCategory.ANSWERABLE, 14L,
                QuestionCategory.SAME_SUBJECT, 4L,
                QuestionCategory.UNRELATED, 4L,
                QuestionCategory.FOLLOW_UP, 6L));
        Map<String, Long> answerableByLanguage = set.questions().stream()
                .filter(question -> question.category() == QuestionCategory.ANSWERABLE)
                .collect(Collectors.groupingBy(EvaluationQuestion::language, Collectors.counting()));
        assertThat(answerableByLanguage).containsExactlyInAnyOrderEntriesOf(Map.of("pt", 7L, "en", 7L));
    }

    @Test
    void readsEveryField() {
        Map<String, EvaluationQuestion> byId = reader.read(EvaluationSetReader.DEFAULT_RESOURCE).questions().stream()
                .collect(Collectors.toMap(EvaluationQuestion::id, Function.identity()));

        EvaluationQuestion followUp = byId.get("trample-then-first-strike");
        assertThat(followUp.category()).isEqualTo(QuestionCategory.FOLLOW_UP);
        assertThat(followUp.language()).isEqualTo("pt");
        assertThat(followUp.previousQuestion()).isEqualTo("Como funciona o trample?");
        assertThat(followUp.question()).isEqualTo("E se ela também tiver first strike?");
        assertThat(followUp.expectedRules()).containsExactly("702.7", "510.4", "702.4b");
        assertThat(byId.get("summoning-sickness").expectedRules()).containsExactly("302.6", "702.10");
    }

    /** Sem aspas, 702.10 viraria 702.1: o leitor recusa em vez de trocar a regra. */
    @Test
    void ruleWithoutQuotesIsRefused() {
        assertThatThrownBy(() -> reader.read("evaluation/rule-without-quotes.yaml"))
                .isInstanceOf(InvalidEvaluationSetException.class)
                .hasMessageContaining("rule-without-quotes.yaml");
    }

    @Test
    void unknownFieldIsRefused() {
        assertThatThrownBy(() -> reader.read("evaluation/unknown-field.yaml"))
                .isInstanceOf(InvalidEvaluationSetException.class)
                .hasMessageContaining("expectedRule");
    }

    @Test
    void setThatDoesNotMeasureIsRefusedWithEveryProblem() {
        assertThatThrownBy(() -> reader.read("evaluation/invalid-set.yaml"))
                .isInstanceOfSatisfying(InvalidEvaluationSetException.class, e -> assertThat(e.getProblems())
                        .isEqualTo(List.of("trample: ANSWERABLE sem regra esperada", "cake: sem categoria")));
    }

    @Test
    void missingFile() {
        assertThatThrownBy(() -> reader.read("evaluation/missing.yaml"))
                .isInstanceOf(InvalidEvaluationSetException.class)
                .hasMessageContaining("não encontrado");
    }
}
