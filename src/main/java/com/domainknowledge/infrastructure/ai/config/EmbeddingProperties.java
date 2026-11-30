package com.domainknowledge.infrastructure.ai.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Como a aplicação gera embeddings ({@code ai.embedding.*}), seja qual for o
 * provedor. Embedding é a lista de números (vetor) que representa o sentido
 * de um texto; textos de sentido parecido geram vetores próximos.
 *
 * @param dimensions          quantos números tem cada vetor; precisa bater com
 *                            a coluna {@code vector(768)} do banco
 * @param batchSize           trechos por chamada ao provedor. No Gemini, cada
 *                            trecho do lote conta como uma requisição (plan
 *                            002, §15): o lote economiza ida e volta, não cota
 * @param requestsPerMinute   teto de requisições por minuto, abaixo do limite
 *                            do provedor (100 no plano gratuito)
 * @param tokensPerMinute     teto de tokens por minuto, abaixo do limite do
 *                            provedor (30 mil no plano gratuito)
 * @param maxRateLimitRetries quantas vezes esperar e repetir um lote recusado
 *                            por limite por minuto ({@code 429})
 */
@Builder
@Validated
@ConfigurationProperties("ai.embedding")
public record EmbeddingProperties(
        @Positive int dimensions,
        @Positive int batchSize,
        @Positive int requestsPerMinute,
        @Positive int tokensPerMinute,
        @Min(0) int maxRateLimitRetries) {
}
