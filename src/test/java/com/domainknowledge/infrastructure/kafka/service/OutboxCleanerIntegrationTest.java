package com.domainknowledge.infrastructure.kafka.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.kafka.model.NewOutboxEvent;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import com.domainknowledge.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A8: a limpeza apaga só os publicados mais velhos que o prazo (7 dias). Numa
 * transação desfeita no fim, pra o publicador da aplicação não mexer nas
 * linhas do teste.
 */
@IntegrationTest
class OutboxCleanerIntegrationTest {

    private static final String TOPIC = "outbox-cleaner-test";

    @Autowired
    OutboxCleaner cleaner;

    @Autowired
    OutboxRepository repository;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate transaction;

    @Test
    void deletesOnlyPublishedOlderThanTheRetention() {
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            Instant now = Instant.now();
            long old = insert("old", "{}", now.minus(Duration.ofDays(9)));
            repository.markPublished(old, now.minus(Duration.ofDays(8)));
            long recent = insert("recent", "{}", now.minus(Duration.ofDays(2)));
            repository.markPublished(recent, now.minus(Duration.ofDays(1)));
            insert("pending", "{}", now.minus(Duration.ofDays(30)));

            cleaner.cleanUp();

            List<String> left = jdbc.sql("select message_key from outbox_event where topic = ? order by id")
                    .param(TOPIC).query(String.class).list();
            assertThat(left).containsExactly("recent", "pending");
        });
    }

    private long insert(String key, String payload, Instant createdAt) {
        return repository.insert(NewOutboxEvent.builder()
                .topic(TOPIC).key(key).payload(payload).createdAt(createdAt).build());
    }
}
