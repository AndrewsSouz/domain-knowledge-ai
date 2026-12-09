package com.domainknowledge.spike.claimcheck;

import java.util.List;
import lombok.Builder;

/** Como a pergunta terminou: respondida, ou recusada com o motivo. */
@Builder
record Outcome(Status status, String answer, int attempts, List<String> problems) {

    enum Status { APPROVED, NOT_ANSWERED, REFUSED }

    static Outcome of(Status status, CheckState state) {
        return builder()
                .status(status)
                .answer(status == Status.APPROVED ? state.draft().answer() : null)
                .attempts(state.attempt())
                .problems(state.problems())
                .build();
    }
}
