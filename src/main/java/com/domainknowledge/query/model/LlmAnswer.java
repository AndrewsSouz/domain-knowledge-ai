package com.domainknowledge.query.model;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import java.util.List;
import lombok.Builder;

/**
 * O formato em que o LLM responde: saída estruturada (<i>structured
 * output</i>), um JSON que a aplicação converte neste record, em vez de
 * texto livre (spec 003, RF6). O Spring AI gera o JSON Schema daqui, com as
 * descrições, e manda junto da pergunta.
 *
 * <p>O {@code FakeChatModel} responde neste formato; mudou aqui, muda lá.
 */
@Builder
public record LlmAnswer(
        @JsonPropertyDescription("false when the excerpts do not answer the question")
        boolean answered,
        @JsonPropertyDescription("the answer, citing the excerpts used as [n]")
        String answer,
        @JsonPropertyDescription("numbers of the excerpts used in the answer")
        List<Integer> citations) {
}
