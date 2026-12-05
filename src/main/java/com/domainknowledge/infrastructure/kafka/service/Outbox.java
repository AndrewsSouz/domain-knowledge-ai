package com.domainknowledge.infrastructure.kafka.service;

import com.domainknowledge.infrastructure.kafka.model.NewOutboxEvent;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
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
 *
 * <p>Junto com o evento vai o contexto do trace atual, no formato do
 * cabeçalho W3C {@code traceparent} (ADR 0014): o publicador continua esse
 * trace, e o upload, a publicação e a indexação ficam num trace só, mesmo
 * que o evento espere minutos no outbox.
 */
@Service
@RequiredArgsConstructor
public class Outbox {

    /** O cabeçalho W3C com o trace id e o span id de quem gravou. */
    public static final String TRACEPARENT = "traceparent";

    private final OutboxRepository repository;
    private final JsonMapper json;
    private final Clock clock;
    private final Tracer tracer;
    private final Propagator propagator;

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
        repository.insert(NewOutboxEvent.builder()
                .topic(topic)
                .key(key)
                .payload(json.writeValueAsString(payload))
                .createdAt(clock.instant())
                .traceParent(currentTraceParent())
                .build());
    }

    /** O {@code traceparent} do span atual; nulo fora de um trace. */
    private String currentTraceParent() {
        TraceContext context = tracer.currentTraceContext().context();
        if (context == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        propagator.inject(context, headers, Map::put);
        return headers.get(TRACEPARENT);
    }
}
