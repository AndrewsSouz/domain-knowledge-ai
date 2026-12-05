package com.domainknowledge.infrastructure.kafka.model;

import java.time.Instant;
import lombok.Builder;

/**
 * Evento gravado no outbox, esperando a publicação (spec 006, ADR 0013).
 *
 * @param id       sequencial: a ordem de publicação
 * @param key      chave da mensagem no Kafka (a partição sai dela)
 * @param payload  o evento em JSON, publicado como está
 * @param attempts tentativas de publicação que falharam
 */
@Builder
public record OutboxEvent(long id, String topic, String key, String payload, Instant createdAt, int attempts) {
}
