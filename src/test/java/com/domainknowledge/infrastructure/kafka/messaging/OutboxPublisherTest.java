package com.domainknowledge.infrastructure.kafka.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.domainknowledge.infrastructure.kafka.config.OutboxProperties;
import com.domainknowledge.infrastructure.kafka.model.OutboxBacklog;
import com.domainknowledge.infrastructure.kafka.model.OutboxEvent;
import com.domainknowledge.infrastructure.kafka.model.OutboxEventPublished;
import com.domainknowledge.infrastructure.kafka.repository.OutboxRepository;
import com.domainknowledge.support.ManualClock;
import io.micrometer.observation.ObservationRegistry;
import java.net.ConnectException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** Ordem, marcação e parada do lote no primeiro erro (spec 006, plan §6); logs do ciclo (revisão, R14). */
class OutboxPublisherTest {

    private static final Instant NOW = Instant.parse("2026-12-05T12:00:00Z");
    private static final String TOPIC = "document-uploaded";

    private final OutboxRepository repository = mock(OutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final ApplicationEventPublisher applicationEvents = mock(ApplicationEventPublisher.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final ManualClock clock = new ManualClock(NOW);
    private OutboxPublisher publisher;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        OutboxProperties properties = OutboxProperties.builder()
                .pollInterval(Duration.ofSeconds(2)).batchSize(50).warnAfter(Duration.ofMinutes(1))
                .retention(Duration.ofDays(7)).cleanupInterval(Duration.ofHours(1)).build();
        publisher = new OutboxPublisher(repository, kafka, applicationEvents,
                new TransactionTemplate(transactionManager), properties, clock, ObservationRegistry.NOOP);
        when(repository.backlog()).thenReturn(OutboxBacklog.builder().pending(0).build());
    }

    @Test
    void publishesInOrderMarkingEachAndTellingTheDomain() {
        when(repository.lockPending(50)).thenReturn(List.of(event(1, "a"), event(2, "b")));
        when(kafka.send(eq(TOPIC), anyString(), anyString())).thenAnswer(call -> sent(call.getArgument(1)));

        assertThat(publisher.publishPending()).isEqualTo(2);

        InOrder order = inOrder(kafka, repository, applicationEvents);
        order.verify(kafka).send(TOPIC, "a", "{\"n\":1}");
        order.verify(repository).markPublished(1, NOW);
        order.verify(applicationEvents).publishEvent(OutboxEventPublished.builder()
                .topic(TOPIC).key("a").createdAt(NOW.minusSeconds(1)).publishedAt(NOW).build());
        order.verify(kafka).send(TOPIC, "b", "{\"n\":2}");
        order.verify(repository).markPublished(2, NOW);
        verify(repository, never()).recordFailure(anyLong(), anyString());
    }

    @Test
    void stopsTheBatchAtTheFirstFailure() {
        when(repository.lockPending(50)).thenReturn(List.of(event(1, "a"), event(2, "b"), event(3, "c")));
        when(kafka.send(TOPIC, "a", "{\"n\":1}")).thenReturn(sent("a"));
        when(kafka.send(TOPIC, "b", "{\"n\":2}"))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("Topic not present in metadata")));

        assertThat(publisher.publishPending()).isEqualTo(1);

        verify(repository).markPublished(1, NOW);
        verify(repository).recordFailure(eq(2L), startsWith("TimeoutException: Topic not present"));
        verify(kafka, never()).send(TOPIC, "c", "{\"n\":3}");
        verify(repository, never()).markPublished(eq(2L), any());
        verify(repository, never()).markPublished(eq(3L), any());
    }

    /**
     * Spec 006, A4: o listener do domínio falhou depois do envio. A exceção
     * sai do ciclo e desfaz a transação do lote: o evento continua pendente e
     * sai de novo (pelo menos uma vez).
     */
    @Test
    void domainListenerFailureUndoesTheBatch() {
        when(repository.lockPending(50)).thenReturn(List.of(event(1, "a")));
        when(kafka.send(TOPIC, "a", "{\"n\":1}")).thenReturn(sent("a"));
        doThrow(new IllegalStateException("banco fora")).when(applicationEvents).publishEvent(any(Object.class));

        assertThatThrownBy(() -> publisher.publishPending()).isInstanceOf(IllegalStateException.class);

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    /**
     * Revisão da fatia 7, R14: com o banco fora, a transação nem abre. O
     * primeiro ciclo avisa com {@code WARN}, sem stack trace; os seguintes
     * ficam quietos até passar {@link OutboxPublisher#WARN_EVERY}; a volta é
     * avisada.
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void databaseDownWarnsOnceThenEveryMinuteAndTellsTheReturn(CapturedOutput output) {
        doThrow(new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                new ConnectException("Connection refused")))
                .when(transactionManager).getTransaction(any());

        publisher.publishOnSchedule();
        publisher.publishOnSchedule();
        clock.advance(Duration.ofSeconds(30));
        publisher.publishOnSchedule();

        assertThat(countOf(output, "Banco indisponível")).isEqualTo(1);
        assertThat(output.getOut()).contains("Banco indisponível; o outbox espera ele voltar "
                + "(ConnectException: Connection refused)");

        clock.advance(Duration.ofSeconds(30));
        publisher.publishOnSchedule();

        assertThat(output.getOut()).contains("Banco indisponível há 1 min; o outbox espera ele voltar");
        assertThat(countOf(output, "Banco indisponível")).isEqualTo(2);

        doReturn(new SimpleTransactionStatus()).when(transactionManager).getTransaction(any());
        when(repository.lockPending(anyInt())).thenReturn(List.of());
        clock.advance(Duration.ofSeconds(5));
        publisher.publishOnSchedule();
        publisher.publishOnSchedule();

        assertThat(countOf(output, "Banco de volta depois de 1 min 5 s; o outbox voltou a publicar")).isEqualTo(1);
        assertThat(output.getOut()).doesNotContain("ERROR").doesNotContain("\tat ");
    }

    /** O listener do domínio que falha é bug: {@code ERROR} com stack trace, a cada ciclo. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void domainListenerFailureInTheCycleIsAnError(CapturedOutput output) {
        when(repository.lockPending(50)).thenReturn(List.of(event(1, "a")));
        when(kafka.send(TOPIC, "a", "{\"n\":1}")).thenReturn(sent("a"));
        doThrow(new IllegalStateException("listener quebrado")).when(applicationEvents).publishEvent(any(Object.class));

        publisher.publishOnSchedule();

        assertThat(output.getOut())
                .contains("ERROR")
                .contains("Lote do outbox desfeito")
                .contains("java.lang.IllegalStateException: listener quebrado")
                .doesNotContain("Banco indisponível");
    }

    @Test
    void emptyOutboxSendsNothing() {
        when(repository.lockPending(anyInt())).thenReturn(List.of());

        assertThat(publisher.publishPending()).isZero();

        verify(kafka, never()).send(anyString(), anyString(), anyString());
    }

    private static int countOf(CapturedOutput output, String text) {
        return output.getOut().split(Pattern.quote(text), -1).length - 1;
    }

    private static OutboxEvent event(long id, String key) {
        return OutboxEvent.builder()
                .id(id).topic(TOPIC).key(key).payload("{\"n\":" + id + "}").createdAt(NOW.minusSeconds(1)).build();
    }

    private static CompletableFuture<SendResult<String, String>> sent(String key) {
        RecordMetadata metadata = new RecordMetadata(new TopicPartition(TOPIC, 0), 0, 0, 0, 0, 0);
        return CompletableFuture.completedFuture(new SendResult<>(new ProducerRecord<>(TOPIC, key, ""), metadata));
    }
}
