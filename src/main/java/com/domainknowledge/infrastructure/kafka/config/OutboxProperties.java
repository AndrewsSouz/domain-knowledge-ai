package com.domainknowledge.infrastructure.kafka.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lombok.Builder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Outbox ({@code outbox.*}, spec 006, plan §9).
 *
 * @param pollInterval    intervalo entre o fim de um ciclo do publicador e o
 *                        começo do próximo
 * @param batchSize       eventos lidos por ciclo
 * @param warnAfter       pendente mais velho que isso vira {@code WARN}
 * @param retention       publicado mais velho que isso é apagado (RF8)
 * @param cleanupInterval intervalo entre duas limpezas
 */
@Builder
@Validated
@ConfigurationProperties("outbox")
public record OutboxProperties(
        @NotNull Duration pollInterval,
        @Min(1) @Max(1000) int batchSize,
        @NotNull Duration warnAfter,
        @NotNull Duration retention,
        @NotNull Duration cleanupInterval) {
}
