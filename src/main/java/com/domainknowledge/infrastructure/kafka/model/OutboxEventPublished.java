package com.domainknowledge.infrastructure.kafka.model;

import java.time.Instant;
import lombok.Builder;

/**
 * Evento do Spring, publicado pelo {@code OutboxPublisher} dentro da transação
 * do lote, logo depois que o Kafka confirma uma mensagem do outbox. O domínio
 * dono do tópico escuta e atualiza o próprio dado (o documento vira
 * {@code QUEUED}, spec 006, RF2) sem que a infraestrutura o conheça.
 */
@Builder
public record OutboxEventPublished(String topic, String key, Instant createdAt, Instant publishedAt) {
}
