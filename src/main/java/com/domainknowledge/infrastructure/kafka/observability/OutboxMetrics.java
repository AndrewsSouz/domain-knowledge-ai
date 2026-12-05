package com.domainknowledge.infrastructure.kafka.observability;

import com.domainknowledge.infrastructure.kafka.model.OutboxBacklog;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Os pendentes no outbox e há quanto tempo o mais velho espera, nos gauges
 * {@code dka.outbox.pending} e {@code dka.outbox.oldest.age} (spec 007, RF5).
 * Contados no banco a cada {@code metrics.refresh-interval}, como o
 * {@code dka.documents}; com o banco fora, ficam com o último valor.
 */
@Slf4j
@Component
public class OutboxMetrics {

    private final OutboxRepository repository;
    private final Clock clock;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestAgeSeconds = new AtomicLong();

    public OutboxMetrics(OutboxRepository repository, Clock clock, MeterRegistry meters) {
        this.repository = repository;
        this.clock = clock;
        Gauge.builder("dka.outbox.pending", pending, AtomicLong::get)
                .description("Eventos esperando a publicação no Kafka")
                .register(meters);
        Gauge.builder("dka.outbox.oldest.age", oldestAgeSeconds, AtomicLong::get)
                .description("Há quanto tempo o pendente mais velho espera; zero sem pendente")
                .baseUnit("seconds")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${metrics.refresh-interval}")
    public void refresh() {
        try {
            OutboxBacklog backlog = repository.backlog();
            pending.set(backlog.pending());
            oldestAgeSeconds.set(backlog.oldestCreatedAt() == null
                    ? 0
                    : Duration.between(backlog.oldestCreatedAt(), clock.instant()).toSeconds());
        } catch (DataAccessException e) {
            log.debug("Contagem do outbox pulada: {}", e.getMessage());
        }
    }
}
