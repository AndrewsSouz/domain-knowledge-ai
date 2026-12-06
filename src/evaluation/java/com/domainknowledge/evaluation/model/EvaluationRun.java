package com.domainknowledge.evaluation.model;

import java.time.Instant;
import java.util.List;
import lombok.Builder;

/** Uma execução da avaliação: quando, com que configuração e o que cada pergunta deu. */
@Builder
public record EvaluationRun(
        Instant startedAt,
        Instant finishedAt,
        RunConfiguration configuration,
        List<QuestionOutcome> outcomes) {

    public EvaluationRun {
        outcomes = outcomes == null ? List.of() : List.copyOf(outcomes);
    }
}
