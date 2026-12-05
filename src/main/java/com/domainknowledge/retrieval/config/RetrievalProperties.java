package com.domainknowledge.retrieval.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Recuperação dos trechos ({@code retrieval.*}). Top-k são os <i>k</i>
 * trechos mais parecidos com a pergunta.
 *
 * @param defaultTopK         quantos trechos voltam quando o pedido não diz
 * @param maxTopK             o máximo que um pedido pode pedir
 * @param similarityThreshold limiar de similaridade: score mínimo (de 0 a 1)
 *                            pra um trecho contar como relevante. A busca
 *                            sempre devolve <i>k</i> trechos, mesmo sem
 *                            nenhum ter a ver com a pergunta; o limiar corta
 *                            os que não têm (spec 003, RF3). Vale pro modelo
 *                            de embedding em que foi medido
 */
@Builder
@Validated
@ConfigurationProperties("retrieval")
public record RetrievalProperties(
        @Positive int defaultTopK,
        @Positive int maxTopK,
        @DecimalMin("0.0") @DecimalMax("1.0") double similarityThreshold) {
}
