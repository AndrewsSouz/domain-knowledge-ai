package com.domainknowledge.spike.claimcheck;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import lombok.Builder;

/** O que o juiz devolve: um veredito por frase da resposta. */
@Builder
record Judgement(List<SentenceVerdict> verdicts) {

    enum Verdict { SUPPORTED, CONTRADICTED, NOT_FOUND }

    @Builder
    record SentenceVerdict(
            @JsonPropertyDescription("number of the sentence being checked") int sentence,
            @JsonPropertyDescription("SUPPORTED, CONTRADICTED or NOT_FOUND") Verdict verdict,
            @JsonPropertyDescription("text copied word for word from one excerpt; empty when NOT_FOUND") String quote,
            @JsonPropertyDescription("one short sentence explaining the verdict") String reason) {
    }
}
