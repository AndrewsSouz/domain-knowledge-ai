package com.domainknowledge.infrastructure.kafka.repository;

import com.domainknowledge.infrastructure.kafka.model.OutboxBacklog;
import com.domainknowledge.infrastructure.kafka.model.NewOutboxEvent;
import com.domainknowledge.infrastructure.kafka.model.OutboxEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Acesso à tabela {@code outbox_event} com SQL direto (plan 006 §4). */
@Repository
@RequiredArgsConstructor
public class OutboxRepository {

    private final JdbcClient jdbcClient;

    /** @return o id do evento gravado */
    public long insert(NewOutboxEvent event) {
        return jdbcClient.sql("""
                        insert into outbox_event (topic, message_key, payload, created_at, trace_parent)
                        values (?, ?, cast(? as jsonb), ?, ?)
                        returning id
                        """)
                .params(event.topic(), event.key(), event.payload(), Timestamp.from(event.createdAt()),
                        event.traceParent())
                .query(Long.class)
                .single();
    }

    /**
     * Os pendentes mais antigos, travados até o fim da transação. Com
     * {@code skip locked}, outra instância pula os que já estão travados e
     * pega os seguintes, em vez de esperar (spec 006, RF4).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<OutboxEvent> lockPending(int limit) {
        return jdbcClient.sql("""
                        select id, topic, message_key, payload::text as payload, created_at, attempts, trace_parent
                          from outbox_event
                         where published_at is null
                         order by id
                         limit ?
                           for update skip locked
                        """)
                .param(limit)
                .query((rs, row) -> OutboxEvent.builder()
                        .id(rs.getLong("id"))
                        .topic(rs.getString("topic"))
                        .key(rs.getString("message_key"))
                        .payload(rs.getString("payload"))
                        .createdAt(rs.getTimestamp("created_at").toInstant())
                        .attempts(rs.getInt("attempts"))
                        .traceParent(rs.getString("trace_parent"))
                        .build())
                .list();
    }

    public void markPublished(long id, Instant publishedAt) {
        jdbcClient.sql("update outbox_event set published_at = ? where id = ?")
                .params(Timestamp.from(publishedAt), id)
                .update();
    }

    public void recordFailure(long id, String error) {
        jdbcClient.sql("update outbox_event set attempts = attempts + 1, last_error = ? where id = ?")
                .params(error, id)
                .update();
    }

    /** Apaga os publicados antes de {@code limit}; pendente nunca sai. @return quantos saíram */
    public int deletePublishedBefore(Instant limit) {
        return jdbcClient.sql("delete from outbox_event where published_at < ?")
                .param(Timestamp.from(limit))
                .update();
    }

    public OutboxBacklog backlog() {
        return jdbcClient.sql("select count(*), min(created_at) from outbox_event where published_at is null")
                .query((rs, row) -> {
                    Timestamp oldest = rs.getTimestamp(2);
                    return OutboxBacklog.builder()
                            .pending(rs.getLong(1))
                            .oldestCreatedAt(oldest == null ? null : oldest.toInstant())
                            .build();
                })
                .single();
    }
}
