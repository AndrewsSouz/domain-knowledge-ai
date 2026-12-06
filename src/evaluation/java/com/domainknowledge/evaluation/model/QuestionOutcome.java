package com.domainknowledge.evaluation.model;

import java.time.Duration;
import java.util.List;
import lombok.Builder;

/**
 * O que a aplicação devolveu numa pergunta do conjunto, já conferido contra
 * o esperado (spec 007, RF11).
 *
 * @param retrievalRank posição (1 a 5) do primeiro trecho da regra esperada na
 *                      busca; nulo quando nenhum dos 5 é dela, ou quando a
 *                      pergunta não tem regra esperada
 * @param citedExpected alguma fonte da resposta é da regra esperada
 * @param retrieved     os 5 trechos da busca pela pergunta (a reescrita, na
 *                      continuação), pro relatório: nas recusas, mostram
 *                      quão perto do limiar a pergunta chegou
 * @param sources       as fontes da resposta, pro relatório
 * @param rewrittenQuestion na continuação, a pergunta reescrita que foi pra busca
 * @param elapsed       tempo da resposta, medido por quem perguntou (na
 *                      continuação, só o da continuação)
 * @param tokens        tokens do LLM gastos na pergunta (na continuação,
 *                      reescrita e resposta)
 * @param error         a falha que impediu a medida (erro da API, fora a espera
 *                      do {@code 503}); nulo quando a pergunta foi medida
 */
@Builder
public record QuestionOutcome(
        EvaluationQuestion question,
        Integer retrievalRank,
        boolean answered,
        boolean citedExpected,
        List<ReturnedSource> retrieved,
        List<ReturnedSource> sources,
        String rewrittenQuestion,
        Duration elapsed,
        double tokens,
        String error) {

    public QuestionOutcome {
        retrieved = retrieved == null ? List.of() : List.copyOf(retrieved);
        sources = sources == null ? List.of() : List.copyOf(sources);
    }

    /** Medida: a pergunta chegou ao fim sem erro. */
    public boolean measured() {
        return error == null;
    }

    /** Acertou: respondeu citando a regra esperada, ou não respondeu o que não tinha resposta. */
    public boolean correct() {
        if (!measured()) {
            return false;
        }
        return question.category().expectsAnswer() ? answered && citedExpected : !answered;
    }
}
