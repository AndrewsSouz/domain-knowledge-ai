package com.domainknowledge.spike.claimcheck;

import java.util.List;
import lombok.Builder;

/**
 * O que anda pelo grafo. Cada nó devolve uma cópia nova; nada muda no lugar.
 *
 * @param draft     a resposta em conferência; ausente, o grafo começa escrevendo
 * @param attempt   quantas respostas já foram conferidas ou escritas
 * @param judgement o último julgamento, ausente até o juiz rodar
 * @param problems  o que a conferência da tentativa atual achou
 */
@Builder(toBuilder = true)
record CheckState(String question, List<Excerpt> excerpts, Draft draft, int attempt,
        Judgement judgement, List<String> problems) {

    static CheckState of(String question, List<Excerpt> excerpts) {
        return builder().question(question).excerpts(excerpts).problems(List.of()).build();
    }

    /** Começa com uma resposta pronta, pra testar só a conferência. */
    static CheckState withDraft(String question, List<Excerpt> excerpts, String answer) {
        return of(question, excerpts).toBuilder()
                .draft(Draft.builder().answered(true).answer(answer).build())
                .attempt(1)
                .build();
    }

    boolean hasProblems() {
        return !problems.isEmpty();
    }
}
