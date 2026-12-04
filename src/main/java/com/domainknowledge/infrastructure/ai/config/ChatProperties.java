package com.domainknowledge.infrastructure.ai.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Como a aplicação fala com o LLM ({@code ai.chat.*}), seja qual for o
 * provedor. Modelo e temperatura são do provedor e ficam nas propriedades
 * dele ({@code spring.ai.<provedor>.chat.*}).
 *
 * @param timeout           quanto esperar a resposta do provedor antes de
 *                          desistir ({@code 503})
 * @param maxRateLimitWait  limite por minuto ({@code 429}) com espera até
 *                          aqui: espera e tenta uma vez de novo; acima,
 *                          {@code 503} com {@code Retry-After} (spec 003, RF7)
 * @param defaultRetryAfter espera quando o provedor manda {@code 429} sem
 *                          dizer quanto esperar
 */
@Builder
@Validated
@ConfigurationProperties("ai.chat")
public record ChatProperties(
        @NotNull Duration timeout,
        @NotNull Duration maxRateLimitWait,
        @NotNull Duration defaultRetryAfter) {
}
