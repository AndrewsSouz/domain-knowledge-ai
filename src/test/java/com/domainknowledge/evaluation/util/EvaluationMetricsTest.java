package com.domainknowledge.evaluation.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.domainknowledge.evaluation.model.EvaluationQuestion;
import com.domainknowledge.evaluation.model.MetricSummary;
import com.domainknowledge.evaluation.model.QuestionCategory;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** As medidas da avaliação com respostas fixas (spec 007, A8). */
class EvaluationMetricsTest {

    @Test
    void recallAndMrrCountOnlyQuestionsThatExpectAnAnswer() {
        List<QuestionOutcome> outcomes = List.of(
                answered(QuestionCategory.ANSWERABLE, 1, true),
                answered(QuestionCategory.ANSWERABLE, 2, true),
                answered(QuestionCategory.FOLLOW_UP, null, false),
                answered(QuestionCategory.ANSWERABLE, 4, true),
                refused(QuestionCategory.UNRELATED));

        MetricSummary summary = EvaluationMetrics.summarize(outcomes);

        assertThat(summary.retrievalMeasured()).isEqualTo(4);
        assertThat(summary.recallAt5()).isCloseTo(0.75, within(1e-9));
        // (1 + 1/2 + 0 + 1/4) / 4
        assertThat(summary.mrr()).isCloseTo(0.4375, within(1e-9));
    }

    @Test
    void citationAndFalseNegatives() {
        List<QuestionOutcome> outcomes = List.of(
                answered(QuestionCategory.ANSWERABLE, 1, true),
                answered(QuestionCategory.ANSWERABLE, 1, false),
                refused(QuestionCategory.ANSWERABLE),
                refused(QuestionCategory.FOLLOW_UP));

        MetricSummary summary = EvaluationMetrics.summarize(outcomes);

        assertThat(summary.cited()).isEqualTo(1);
        assertThat(summary.falseNegatives()).isEqualTo(2);
    }

    @Test
    void refusalsAndFalsePositives() {
        List<QuestionOutcome> outcomes = List.of(
                refused(QuestionCategory.SAME_SUBJECT),
                refused(QuestionCategory.UNRELATED),
                answered(QuestionCategory.SAME_SUBJECT, null, false));

        MetricSummary summary = EvaluationMetrics.summarize(outcomes);

        assertThat(summary.correctRefusals()).isEqualTo(2);
        assertThat(summary.falsePositives()).isEqualTo(1);
        assertThat(summary.recallAt5()).isNull();
        assertThat(summary.mrr()).isNull();
    }

    @Test
    void errorsAreCountedApartAndLeftOutOfTheMeasures() {
        QuestionOutcome failed = QuestionOutcome.builder()
                .question(question(QuestionCategory.ANSWERABLE))
                .elapsed(Duration.ofSeconds(30))
                .error("502 Resposta do LLM fora do formato")
                .build();

        MetricSummary summary = EvaluationMetrics.summarize(List.of(answered(QuestionCategory.ANSWERABLE, 1, true), failed));

        assertThat(summary.questions()).isEqualTo(2);
        assertThat(summary.errors()).isEqualTo(1);
        assertThat(summary.retrievalMeasured()).isEqualTo(1);
        assertThat(summary.recallAt5()).isEqualTo(1.0);
        assertThat(summary.p95()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void percentilesByNearestRank() {
        List<Duration> times = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).stream()
                .map(Duration::ofSeconds)
                .toList();

        assertThat(EvaluationMetrics.percentile(times, 0.50)).isEqualTo(Duration.ofSeconds(5));
        assertThat(EvaluationMetrics.percentile(times, 0.95)).isEqualTo(Duration.ofSeconds(10));
        assertThat(EvaluationMetrics.percentile(List.of(Duration.ofSeconds(3)), 0.50)).isEqualTo(Duration.ofSeconds(3));
        assertThat(EvaluationMetrics.percentile(List.of(), 0.95)).isEqualTo(Duration.ZERO);
    }

    @Test
    void tokensPerQuestionIsTheAverageOfTheMeasured() {
        QuestionOutcome withTokens = QuestionOutcome.builder()
                .question(question(QuestionCategory.ANSWERABLE))
                .answered(true)
                .elapsed(Duration.ofSeconds(2))
                .tokens(3000)
                .build();
        List<QuestionOutcome> outcomes = List.of(withTokens, refused(QuestionCategory.UNRELATED));

        assertThat(EvaluationMetrics.summarize(outcomes).tokensPerQuestion()).isEqualTo(1500);
    }

    @Test
    void emptyGroup() {
        MetricSummary summary = EvaluationMetrics.summarize(List.of());

        assertThat(summary.questions()).isZero();
        assertThat(summary.recallAt5()).isNull();
        assertThat(summary.p50()).isEqualTo(Duration.ZERO);
        assertThat(summary.tokensPerQuestion()).isZero();
    }

    private static QuestionOutcome answered(QuestionCategory category, Integer rank, boolean cited) {
        return QuestionOutcome.builder()
                .question(question(category))
                .retrievalRank(rank)
                .answered(true)
                .citedExpected(cited)
                .elapsed(Duration.ofSeconds(2))
                .build();
    }

    private static QuestionOutcome refused(QuestionCategory category) {
        return QuestionOutcome.builder()
                .question(question(category))
                .answered(false)
                .elapsed(Duration.ofSeconds(1))
                .build();
    }

    private static EvaluationQuestion question(QuestionCategory category) {
        return EvaluationQuestion.builder()
                .id("q")
                .category(category)
                .language("pt")
                .question("?")
                .expectedRules(category.expectsAnswer() ? List.of("702.19") : List.of())
                .build();
    }
}
