package com.domainknowledge.infrastructure.kafka.model;

import java.time.Instant;
import lombok.Builder;

/**
 * Eventos esperando publicação.
 *
 * @param oldestCreatedAt quando foi gravado o pendente mais antigo; {@code null} sem pendentes
 */
@Builder
public record OutboxBacklog(long pending, Instant oldestCreatedAt) {
}
