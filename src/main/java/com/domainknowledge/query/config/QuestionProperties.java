package com.domainknowledge.query.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Pergunta respondida pelo LLM ({@code question.*}).
 *
 * @param similarityThreshold limiar de similaridade: score mínimo (de 0 a 1)
 *                            pra um trecho entrar no prompt. A busca sempre
 *                            devolve <i>k</i> trechos, mesmo sem nenhum ter a
 *                            ver com a pergunta; o limiar corta os que não
 *                            têm (spec 003, RF3). Vale pro modelo de
 *                            embedding em que foi medido
 */
@Builder
@Validated
@ConfigurationProperties("question")
public record QuestionProperties(
        @DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
}
