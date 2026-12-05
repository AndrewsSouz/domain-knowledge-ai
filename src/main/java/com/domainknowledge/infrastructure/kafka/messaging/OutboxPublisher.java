package com.domainknowledge.infrastructure.kafka.messaging;

import com.domainknowledge.infrastructure.kafka.config.OutboxProperties;
import com.domainknowledge.infrastructure.kafka.model.OutboxBacklog;
import com.domainknowledge.infrastructure.kafka.model.OutboxEvent;
import com.domainknowledge.infrastructure.kafka.model.OutboxEventPublished;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import com.domainknowledge.infrastructure.kafka.service.Outbox;
import com.domainknowledge.shared.util.DurationFormat;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.transport.ReceiverContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publica no Kafka os eventos do outbox (spec 006, RF2 a RF4; plan §6). A
 * cada ciclo, numa transação: trava os pendentes mais antigos ({@code for
 * update skip locked}, então outra instância pega outros), manda um por vez
 * esperando a confirmação do Kafka, marca cada um como publicado e avisa o
 * domínio com um {@link OutboxEventPublished}. No primeiro erro o lote para:
 * nenhum evento passa na frente de um mais antigo.
 *
 * <p>Se a aplicação cair entre publicar e confirmar a transação, o evento
 * volta a ser pendente e sai de novo (pelo menos uma vez, RF3).
 *
 * <p>Cada envio roda numa observação {@code outbox publish} que continua o
 * trace de quem gravou o evento (o {@code traceparent} guardado, ADR 0014):
 * o span do envio do Kafka nasce dentro dela e leva o trace no cabeçalho da
 * mensagem. Evento sem trace guardado publica no trace do ciclo, como antes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxPublisher {

    /**
     * Teto da espera pela confirmação. O próprio cliente desiste antes:
     * {@code max.block.ms} e {@code delivery.timeout.ms}, 5 s cada, no
     * {@code application.yml}. Isto é só a rede de segurança.
     */
    static final Duration PUBLISH_TIMEOUT = Duration.ofSeconds(12);

    /** Com o Kafka ou o banco fora, o {@code WARN} se repete no máximo uma vez por este intervalo. */
    static final Duration WARN_EVERY = Duration.ofMinutes(1);

    private static final int MAX_ERROR_LENGTH = 1000;

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ApplicationEventPublisher applicationEvents;
    private final TransactionTemplate transaction;
    private final OutboxProperties properties;
    private final Clock clock;
    private final ObservationRegistry observations;

    /** O último ciclo falhou: o próximo que der certo avisa a volta. */
    private volatile boolean failing;

    private volatile Instant lastWarning;

    /** Desde quando o banco está fora; {@code null} com o banco de pé. */
    private volatile Instant databaseDownSince;

    private volatile Instant lastDatabaseWarning;

    /**
     * O ciclo agendado. O banco fora é ambiente, não bug: avisa uma vez, repete
     * no máximo a cada {@link #WARN_EVERY} e avisa a volta. Qualquer outra
     * falha veio de um listener do domínio: a transação do lote foi desfeita,
     * e os eventos (já no Kafka) saem de novo no próximo ciclo.
     */
    @Scheduled(fixedDelayString = "${outbox.poll-interval}")
    void publishOnSchedule() {
        try {
            publishPending();
            databaseBack();
        } catch (TransactionException | DataAccessResourceFailureException | TransientDataAccessException e) {
            databaseUnavailable(e);
        } catch (RuntimeException e) {
            log.error("Lote do outbox desfeito; os eventos são publicados de novo no próximo ciclo", e);
        }
    }

    /** Um ciclo. @return quantos eventos foram publicados */
    public int publishPending() {
        BatchResult result = Objects.requireNonNull(transaction.execute(status -> publishBatch()));
        afterBatch(result);
        return result.published();
    }

    private BatchResult publishBatch() {
        List<OutboxEvent> pending = repository.lockPending(properties.batchSize());
        int published = 0;
        for (OutboxEvent event : pending) {
            Optional<String> error = send(event);
            if (error.isPresent()) {
                repository.recordFailure(event.id(), error.get());
                return BatchResult.builder().published(published).error(error.get()).build();
            }
            Instant now = clock.instant();
            repository.markPublished(event.id(), now);
            applicationEvents.publishEvent(OutboxEventPublished.builder()
                    .topic(event.topic())
                    .key(event.key())
                    .createdAt(event.createdAt())
                    .publishedAt(now)
                    .build());
            published++;
        }
        return BatchResult.builder().published(published).build();
    }

    private Optional<String> send(OutboxEvent event) {
        ReceiverContext<OutboxEvent> context = new ReceiverContext<>(
                (stored, header) -> Outbox.TRACEPARENT.equals(header) ? stored.traceParent() : null);
        context.setCarrier(event);
        Observation observation = Observation.createNotStarted("dka.outbox.publish", () -> context, observations)
                .contextualName("outbox publish")
                .lowCardinalityKeyValue("topic", event.topic())
                .highCardinalityKeyValue("outbox.key", event.key())
                .highCardinalityKeyValue("outbox.waited",
                        DurationFormat.format(Duration.between(event.createdAt(), clock.instant())))
                .start();
        try (Observation.Scope scope = observation.openScope()) {
            Optional<String> error = sendNow(event);
            observation.lowCardinalityKeyValue("outcome", error.isPresent() ? "failed" : "published");
            return error;
        } finally {
            observation.stop();
        }
    }

    private Optional<String> sendNow(OutboxEvent event) {
        try {
            RecordMetadata metadata = kafkaTemplate.send(event.topic(), event.key(), event.payload())
                    .get(PUBLISH_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                    .getRecordMetadata();
            log.debug("Evento {} do outbox publicado em {}, partição {}, offset {}",
                    event.id(), event.topic(), metadata.partition(), metadata.offset());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.of(describe(e));
        } catch (ExecutionException | TimeoutException | RuntimeException e) {
            return Optional.of(describe(e));
        }
    }

    private void afterBatch(BatchResult result) {
        if (result.error() == null) {
            if (failing) {
                failing = false;
                lastWarning = null;
                log.info("Publicação no Kafka retomada; pendentes no outbox: {}", repository.backlog().pending());
            }
            return;
        }
        if (!failing) {
            failing = true;
            log.info("Falha ao publicar no Kafka; os eventos esperam no outbox ({})", result.error());
        }
        warnIfOld(repository.backlog());
    }

    private void warnIfOld(OutboxBacklog backlog) {
        if (backlog.oldestCreatedAt() == null) {
            return;
        }
        Instant now = clock.instant();
        Duration age = Duration.between(backlog.oldestCreatedAt(), now);
        boolean warnedRecently = lastWarning != null && Duration.between(lastWarning, now).compareTo(WARN_EVERY) < 0;
        if (age.compareTo(properties.warnAfter()) >= 0 && !warnedRecently) {
            lastWarning = now;
            log.warn("Kafka indisponível; pendentes no outbox: {}, o mais antigo há {}",
                    backlog.pending(), DurationFormat.format(age));
        }
    }

    private void databaseUnavailable(RuntimeException e) {
        Instant now = clock.instant();
        if (databaseDownSince == null) {
            databaseDownSince = now;
            lastDatabaseWarning = now;
            log.warn("Banco indisponível; o outbox espera ele voltar ({})", describe(e));
        } else if (Duration.between(lastDatabaseWarning, now).compareTo(WARN_EVERY) >= 0) {
            lastDatabaseWarning = now;
            log.warn("Banco indisponível há {}; o outbox espera ele voltar ({})",
                    DurationFormat.format(Duration.between(databaseDownSince, now)), describe(e));
        }
    }

    private void databaseBack() {
        if (databaseDownSince != null) {
            log.info("Banco de volta depois de {}; o outbox voltou a publicar",
                    DurationFormat.format(Duration.between(databaseDownSince, clock.instant())));
            databaseDownSince = null;
        }
    }

    private static String describe(Throwable e) {
        Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
        String message = cause.getClass().getSimpleName()
                + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
        return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
    }

    /** @param error a falha que parou o lote; {@code null} se o lote foi inteiro */
    @Builder
    record BatchResult(int published, String error) {
    }
}
