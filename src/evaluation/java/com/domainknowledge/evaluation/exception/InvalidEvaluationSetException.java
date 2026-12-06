package com.domainknowledge.evaluation.exception;

import java.util.List;
import lombok.Getter;

/** O conjunto de avaliação não pôde ser lido ou não mede o que promete (spec 007, A9). */
@Getter
public class InvalidEvaluationSetException extends RuntimeException {

    private final List<String> problems;

    public InvalidEvaluationSetException(String resource, List<String> problems) {
        super("Conjunto de avaliação inválido (%s): %s".formatted(resource, String.join("; ", problems)));
        this.problems = List.copyOf(problems);
    }

    public InvalidEvaluationSetException(String resource, Throwable cause) {
        super("Conjunto de avaliação ilegível (%s): %s".formatted(resource, cause.getMessage()), cause);
        this.problems = List.of(cause.getMessage());
    }
}
