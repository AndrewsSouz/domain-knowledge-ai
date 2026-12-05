package com.domainknowledge.infrastructure.kafka.service;

import com.domainknowledge.infrastructure.kafka.config.OutboxProperties;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import com.domainknowledge.shared.util.DurationFormat;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Apaga do outbox os eventos publicados há mais que {@code outbox.retention}
 * (spec 006, RF8): dá pra investigar a publicação recente sem a tabela crescer
 * pra sempre. Evento pendente nunca é apagado.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutboxCleaner {

    private final OutboxRepository repository;
    private final OutboxProperties properties;
    private final Clock clock;

    @Scheduled(fixedDelayString = "${outbox.cleanup-interval}")
    public void cleanUp() {
        int deleted = repository.deletePublishedBefore(clock.instant().minus(properties.retention()));
        if (deleted > 0) {
            log.info("Outbox: {} eventos publicados há mais de {} apagados",
                    deleted, DurationFormat.format(properties.retention()));
        }
    }
}
