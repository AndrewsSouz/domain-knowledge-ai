package com.domainknowledge.evaluation.model;

import java.time.Duration;
import lombok.Builder;

/**
 * As medidas de um grupo de perguntas (spec 007, RF11): uma categoria ou o
 * conjunto todo. Os contadores são das perguntas medidas (sem erro).
 *
 * @param questions        perguntas do grupo
 * @param errors           as que não chegaram ao fim (erro da API)
 * @param retrievalMeasured as que esperam resposta e foram medidas: a base do
 *                         recall e do MRR
 * @param recallAt5        fração das que trouxeram um trecho da regra esperada
 *                         entre os 5 da busca; nulo sem base
 * @param mrr              média de 1/posição do primeiro trecho da regra esperada
 *                         (0 quando não veio); nulo sem base
 * @param cited            responderam citando a regra esperada
 * @param falseNegatives   esperavam resposta e disseram "não encontrei"
 * @param correctRefusals  não tinham resposta e disseram "não encontrei"
 * @param falsePositives   não tinham resposta e responderam
 * @param p50              mediana do tempo de resposta
 * @param p95              percentil 95 do tempo de resposta
 * @param tokensPerQuestion média de tokens do LLM por pergunta
 */
@Builder
public record MetricSummary(
        int questions,
        int errors,
        int retrievalMeasured,
        Double recallAt5,
        Double mrr,
        int cited,
        int falseNegatives,
        int correctRefusals,
        int falsePositives,
        Duration p50,
        Duration p95,
        double tokensPerQuestion) {
}
