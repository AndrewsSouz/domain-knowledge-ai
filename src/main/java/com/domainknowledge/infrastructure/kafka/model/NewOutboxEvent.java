package com.domainknowledge.infrastructure.kafka.model;

import java.time.Instant;
import lombok.Builder;

/**
 * Evento a gravar no outbox (spec 006, ADR 0013).
 *
 * @param key         chave da mensagem no Kafka (a partição sai dela)
 * @param payload     o evento em JSON, publicado como está
 * @param traceParent o cabeçalho W3C do trace de quem gravou (ADR 0014);
 *                    nulo sem trace
 */
@Builder
public record NewOutboxEvent(String topic, String key, String payload, Instant createdAt, String traceParent) {
}
