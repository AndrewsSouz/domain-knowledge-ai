package com.domainknowledge.infrastructure.kafka.service;

import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Porta de entrada do outbox (spec 006, ADR 0013): quem quer publicar um
 * evento no Kafka grava aqui, dentro da transação que muda o próprio dado.
 * O {@code OutboxPublisher} manda pro Kafka depois. Nenhum domínio usa o
 * {@code KafkaTemplate} direto.
 */
@Service
@RequiredArgsConstructor
public class Outbox {

    private final OutboxRepository repository;
    private final JsonMapper json;
    private final Clock clock;

    /**
     * Grava o evento pra publicação. Exige uma transação aberta: fora dela, o
     * evento ficaria gravado mesmo se a mudança que o gerou fosse desfeita,
     * que é o dual write que o outbox resolve.
     *
     * @param key     chave da mensagem; eventos com a mesma chave saem na ordem
     * @param payload serializado em JSON, como o consumidor espera
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, String key, Object payload) {
        repository.insert(topic, key, json.writeValueAsString(payload), clock.instant());
    }
}
