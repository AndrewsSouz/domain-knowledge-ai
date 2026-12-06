package com.domainknowledge.evaluation.util;

import com.domainknowledge.evaluation.model.MetricSummary;
import com.domainknowledge.evaluation.model.QuestionOutcome;
import java.time.Duration;
import java.util.List;
import java.util.function.Predicate;

/** As medidas da avaliação (spec 007, RF11) calculadas a partir das respostas conferidas. */
public final class EvaluationMetrics {

    private EvaluationMetrics() {
    }

    public static MetricSummary summarize(List<QuestionOutcome> outcomes) {
        List<QuestionOutcome> measured = outcomes.stream().filter(QuestionOutcome::measured).toList();
        List<QuestionOutcome> expectingAnswer = measured.stream()
                .filter(outcome -> outcome.question().category().expectsAnswer())
                .toList();
        List<QuestionOutcome> expectingRefusal = measured.stream()
                .filter(outcome -> !outcome.question().category().expectsAnswer())
                .toList();
        List<Duration> times = measured.stream().map(QuestionOutcome::elapsed).sorted().toList();

        return MetricSummary.builder()
                .questions(outcomes.size())
                .errors(outcomes.size() - measured.size())
                .retrievalMeasured(expectingAnswer.size())
                .recallAt5(expectingAnswer.isEmpty() ? null : recallAt5(expectingAnswer))
                .mrr(expectingAnswer.isEmpty() ? null : meanReciprocalRank(expectingAnswer))
                .cited(count(expectingAnswer, outcome -> outcome.answered() && outcome.citedExpected()))
                .falseNegatives(count(expectingAnswer, outcome -> !outcome.answered()))
                .correctRefusals(count(expectingRefusal, outcome -> !outcome.answered()))
                .falsePositives(count(expectingRefusal, QuestionOutcome::answered))
                .p50(percentile(times, 0.50))
                .p95(percentile(times, 0.95))
                .tokensPerQuestion(measured.stream().mapToDouble(QuestionOutcome::tokens).average().orElse(0))
                .build();
    }

    /** Fração com um trecho da regra esperada entre os 5 da busca. */
    static double recallAt5(List<QuestionOutcome> outcomes) {
        return (double) count(outcomes, outcome -> outcome.retrievalRank() != null) / outcomes.size();
    }

    /** Média de 1/posição do primeiro trecho da regra esperada; 0 quando ele não veio. */
    static double meanReciprocalRank(List<QuestionOutcome> outcomes) {
        return outcomes.stream()
                .mapToDouble(outcome -> outcome.retrievalRank() == null ? 0 : 1.0 / outcome.retrievalRank())
                .average()
                .orElse(0);
    }

    /**
     * Percentil pelo posto mais próximo: o menor valor com pelo menos
     * {@code p} dos valores até ele. Com poucas perguntas, o p95 é o maior
     * tempo (ou quase).
     */
    static Duration percentile(List<Duration> sorted, double p) {
        if (sorted.isEmpty()) {
            return Duration.ZERO;
        }
        int rank = (int) Math.ceil(p * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }

    private static int count(List<QuestionOutcome> outcomes, Predicate<QuestionOutcome> predicate) {
        return (int) outcomes.stream().filter(predicate).count();
    }
}
