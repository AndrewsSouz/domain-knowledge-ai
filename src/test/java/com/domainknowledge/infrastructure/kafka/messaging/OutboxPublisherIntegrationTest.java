package com.domainknowledge.infrastructure.kafka.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.support.IntegrationTest;
import com.domainknowledge.support.TopicReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * O publicador com o Kafka de verdade (spec 006). O agendado roda junto, a
 * cada 100 ms: os testes conferem o que chega ao tópico, não quem mandou.
 */
@IntegrationTest
class OutboxPublisherIntegrationTest {

    private static final String TOPIC = "outbox-publisher-test";

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxPublisher publisher;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaAdmin kafkaAdmin;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void publishesTheStoredJsonAsIsAndMarksIt() {
        String key = UUID.randomUUID().toString();
        transaction.executeWithoutResult(status -> outbox.append(TOPIC, key, Map.of("documentId", key, "version", 1)));

        await().atMost(Duration.ofSeconds(10)).until(() -> publishedAt(key) != null);

        List<ConsumerRecord<String, String>> records = TopicReader.recordsWithKey(kafkaAdmin, TOPIC, key, 1);
        assertThat(records).hasSize(1);
        // O JSON do banco vai como está, sem virar uma string JSON entre aspas.
        JsonNode value = json.readTree(records.getFirst().value());
        assertThat(value.isObject()).isTrue();
        assertThat(value.get("documentId").asString()).isEqualTo(key);
        assertThat(records.getFirst().headers().lastHeader("__TypeId__")).isNull();
    }

    /** Achado da D1: com o Kafka fora, a falha é do publicador, sem um ERROR com o evento a cada ciclo. */
    @Test
    void kafkaTemplateDoesNotLogEveryFailedSend() {
        assertThat(ReflectionTestUtils.getField(kafkaTemplate, "producerListener"))
                .isNotNull()
                .isNotInstanceOf(LoggingProducerListener.class);
    }

    /** A5: dois publicadores ao mesmo tempo (mais o agendado) e cada evento sai uma vez só. */
    @Test
    void concurrentPublishersSendEachEventOnce() throws Exception {
        String run = UUID.randomUUID().toString();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            keys.add(run + "-" + i);
        }
        transaction.executeWithoutResult(status -> keys.forEach(key -> outbox.append(TOPIC, key, Map.of("key", key))));

        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    int published = 0;
                    while (publishedCount(run) < keys.size()) {
                        published += publisher.publishPending();
                    }
                    return published;
                }));
            }
            for (Future<Integer> result : results) {
                result.get();
            }
        }

        List<String> received = TopicReader.recordsWithKeyPrefix(kafkaAdmin, TOPIC, run + "-", keys.size()).stream()
                .map(ConsumerRecord::key)
                .toList();
        assertThat(received).containsExactlyInAnyOrderElementsOf(keys);
    }

    private Object publishedAt(String key) {
        return jdbc.sql("select published_at from outbox_event where message_key = ?").param(key)
                .query((rs, row) -> rs.getTimestamp(1)).optional().orElse(null);
    }

    private int publishedCount(String run) {
        return jdbc.sql("select count(*) from outbox_event where message_key like ? and published_at is not null")
                .param(run + "-%")
                .query(Integer.class).single();
    }
}
