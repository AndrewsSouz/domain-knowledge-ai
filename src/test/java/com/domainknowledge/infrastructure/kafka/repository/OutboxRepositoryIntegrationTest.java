package com.domainknowledge.infrastructure.kafka.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.infrastructure.kafka.model.OutboxBacklog;
import com.domainknowledge.infrastructure.kafka.model.OutboxEvent;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.support.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.Builder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O outbox no banco (spec 006, plan §4). Cada teste roda numa transação
 * desfeita no fim: o publicador da aplicação, que roda no mesmo contexto, não
 * enxerga linha não confirmada e não publica nada daqui.
 */
@IntegrationTest
class OutboxRepositoryIntegrationTest {

    private static final String TOPIC = "outbox-repository-test";
    private static final Instant T0 = Instant.parse("2026-12-05T12:00:00Z");

    @Autowired
    OutboxRepository repository;

    @Autowired
    Outbox outbox;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void appendRequiresATransaction() {
        assertThatThrownBy(() -> outbox.append(TOPIC, "k", Map.of("a", 1)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void appendStoresTheEventAsJsonWithTopicAndKey() {
        inRolledBackTransaction(() -> {
            outbox.append(TOPIC, "doc-1", Sample.builder().documentId("doc-1").version(2).build());

            OutboxEvent event = repository.lockPending(1000).stream()
                    .filter(e -> TOPIC.equals(e.topic()))
                    .findFirst().orElseThrow();
            assertThat(event.key()).isEqualTo("doc-1");
            assertThat(event.attempts()).isZero();
            JsonNode payload = json.readTree(event.payload());
            assertThat(payload.get("documentId").asString()).isEqualTo("doc-1");
            assertThat(payload.get("version").asInt()).isEqualTo(2);
        });
    }

    @Test
    void locksPendingInInsertionOrderAndSkipsPublished() {
        inRolledBackTransaction(() -> {
            clearTable();
            long first = repository.insert(TOPIC, "a", "{\"n\": 1}", T0);
            long second = repository.insert(TOPIC, "b", "{\"n\": 2}", T0.minusSeconds(60));
            long third = repository.insert(TOPIC, "c", "{\"n\": 3}", T0);
            repository.markPublished(second, T0.plusSeconds(1));

            List<OutboxEvent> pending = repository.lockPending(10);

            // A ordem é a do id (gravação), não a do created_at.
            assertThat(pending).extracting(OutboxEvent::id).containsExactly(first, third);
            assertThat(repository.lockPending(1)).extracting(OutboxEvent::id).containsExactly(first);
        });
    }

    @Test
    void recordsFailures() {
        inRolledBackTransaction(() -> {
            clearTable();
            long id = repository.insert(TOPIC, "a", "{}", T0);

            repository.recordFailure(id, "Kafka fora");
            repository.recordFailure(id, "Kafka fora de novo");

            assertThat(repository.lockPending(1).getFirst().attempts()).isEqualTo(2);
            assertThat(jdbc.sql("select last_error from outbox_event where id = ?").param(id)
                    .query(String.class).single()).isEqualTo("Kafka fora de novo");
        });
    }

    @Test
    void backlogCountsOnlyPendingAndTellsTheOldest() {
        inRolledBackTransaction(() -> {
            clearTable();
            assertThat(repository.backlog()).isEqualTo(OutboxBacklog.builder().pending(0).build());

            repository.insert(TOPIC, "a", "{}", T0);
            repository.insert(TOPIC, "b", "{}", T0.minusSeconds(90));
            long published = repository.insert(TOPIC, "c", "{}", T0.minusSeconds(600));
            repository.markPublished(published, T0);

            assertThat(repository.backlog()).isEqualTo(OutboxBacklog.builder()
                    .pending(2).oldestCreatedAt(T0.minusSeconds(90)).build());
        });
    }

    /** Dentro da transação do teste: some no rollback, e o resto da suíte não perde nada. */
    private void clearTable() {
        jdbc.sql("delete from outbox_event").update();
    }

    private void inRolledBackTransaction(Runnable body) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            body.run();
        });
    }

    @Builder
    record Sample(String documentId, int version) {
    }
}
