package com.domainknowledge.spike.claimcheck;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import lombok.Builder;

/** O que o redator devolve (saída estruturada). */
@Builder
record Draft(
        @JsonPropertyDescription("false when the excerpts do not answer the question") boolean answered,
        @JsonPropertyDescription("the answer, citing the excerpts used as [n]") String answer) {
}
