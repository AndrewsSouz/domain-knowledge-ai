package com.domainknowledge.query.config;

import jakarta.validation.constraints.Positive;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Busca semântica ({@code search.*}). Top-k são os <i>k</i> trechos mais
 * parecidos com a pergunta.
 *
 * @param defaultTopK quantos trechos voltam quando o pedido não diz
 * @param maxTopK     o máximo que um pedido pode pedir
 */
@Builder
@Validated
@ConfigurationProperties("search")
public record SearchProperties(@Positive int defaultTopK, @Positive int maxTopK) {
}
