package com.domainknowledge.infrastructure.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingInterruptedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingQuotaExhaustedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRateLimitedException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingRequestException;
import com.domainknowledge.infrastructure.ai.exception.EmbeddingUnavailableException;
import com.domainknowledge.infrastructure.ai.integration.FakeEmbeddingIntegration;
import com.domainknowledge.infrastructure.ai.model.EmbeddingPurpose;
import com.domainknowledge.shared.service.Sleeper;
import com.domainknowledge.support.ManualClock;
import com.domainknowledge.support.ScriptedEmbeddingIntegration;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Lotes, limite por minuto e repetição, com o provedor roteirizado e o relógio controlado. */
class EmbeddingServiceTest {

    private static final int DIMENSIONS = 8;
    private static final Duration RETRY_AFTER = Duration.ofSeconds(34);

    private final ManualClock clock = new ManualClock(Instant.parse("2026-12-03T12:00:00Z"));
    private final List<Duration> sleeps = new ArrayList<>();
    private final Sleeper sleeper = duration -> {
        sleeps.add(duration);
        clock.advance(duration);
    };
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ScriptedEmbeddingIntegration provider = new ScriptedEmbeddingIntegration(DIMENSIONS);
    private final EmbeddingService service = service(sleeper);

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void splitsIntoBatchesAndKeepsTheOrder() {
        List<String> texts = texts(45);

        List<float[]> vectors = service.embed(texts, EmbeddingPurpose.DOCUMENT);

        assertThat(provider.calls()).extracting(List::size).containsExactly(20, 20, 5);
        assertThat(vectors).hasSize(45);
        FakeEmbeddingIntegration fake = new FakeEmbeddingIntegration(DIMENSIONS);
        assertThat(vectors.get(0)).containsExactly(fake.embed(List.of("texto 0"), EmbeddingPurpose.DOCUMENT).getFirst());
        assertThat(vectors.get(44)).containsExactly(fake.embed(List.of("texto 44"), EmbeddingPurpose.DOCUMENT).getFirst());
    }

    @Test
    void noTextMeansNoCall() {
        assertThat(service.embed(List.of(), EmbeddingPurpose.DOCUMENT)).isEmpty();
        assertThat(provider.calls()).isEmpty();
    }

    @Test
    void waitsForTheLimitPerMinuteBeforeTheBatchThatWouldPassIt() {
        // 90 requisições por minuto, 20 por lote: o 5º lote (81 a 100) espera a janela.
        service.embed(texts(100), EmbeddingPurpose.DOCUMENT);

        assertThat(provider.calls()).hasSize(5);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(60));
    }

    @Test
    void rateLimitedBatchWaitsAndIsRepeated() {
        // A7: 429 duas vezes e depois responde.
        provider.failNext(rateLimited(), rateLimited());

        List<float[]> vectors = service.embed(texts(3), EmbeddingPurpose.DOCUMENT);

        assertThat(vectors).hasSize(3);
        assertThat(provider.calls()).hasSize(3);
        assertThat(sleeps).containsExactly(RETRY_AFTER, RETRY_AFTER);
    }

    @Test
    void givesUpAfterTheConfiguredRateLimitRetries() {
        provider.failNext(rateLimited(), rateLimited(), rateLimited(), rateLimited(), rateLimited(), rateLimited());

        assertThatThrownBy(() -> service.embed(texts(3), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingRateLimitedException.class)
                .hasMessageContaining("depois de 5 esperas");
        // A primeira tentativa e mais 5.
        assertThat(provider.calls()).hasSize(6);
    }

    @Test
    void dailyQuotaFailsRightAway() {
        // A10: cota do dia esgotada não espera nem repete.
        provider.failNext(new EmbeddingQuotaExhaustedException());

        assertThatThrownBy(() -> service.embed(texts(3), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingQuotaExhaustedException.class)
                .hasMessageContaining("reprocesse o documento amanhã");
        assertThat(provider.calls()).hasSize(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void unavailableProviderIsRetriedWithGrowingWaits() {
        provider.failNext(unavailable(), unavailable());

        assertThat(service.embed(texts(3), EmbeddingPurpose.DOCUMENT)).hasSize(3);
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4));
    }

    @Test
    void givesUpWhenTheProviderStaysUnavailable() {
        provider.failNext(unavailable(), unavailable(), unavailable(), unavailable());

        assertThatThrownBy(() -> service.embed(texts(3), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingUnavailableException.class)
                .hasMessageContaining("depois de 3 novas tentativas");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(4), Duration.ofSeconds(8));
        assertThat(provider.calls()).hasSize(4);
    }

    @Test
    void rejectedRequestFailsRightAway() {
        provider.failNext(new EmbeddingRequestException("Chave da API do provedor de embedding inválida"));

        assertThatThrownBy(() -> service.embed(texts(3), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingRequestException.class);
        assertThat(provider.calls()).hasSize(1);
    }

    @Test
    void interruptionDuringAWaitStopsAndKeepsTheThreadInterrupted() {
        EmbeddingService interrupted = service(duration -> {
            throw new InterruptedException();
        });
        provider.failNext(rateLimited());

        assertThatThrownBy(() -> interrupted.embed(texts(3), EmbeddingPurpose.DOCUMENT))
                .isInstanceOf(EmbeddingInterruptedException.class)
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    /**
     * RNF5: cada lote, cada espera pelo limite e o resumo. Um {@code 429} no
     * 1º lote (34 s); depois os lotes 2 a 4 cabem, e o 5º espera o 1º sair
     * da janela (mais 26 s).
     */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void logsTheProgress(CapturedOutput output) {
        provider.failNext(rateLimited());

        service.embed(texts(100), EmbeddingPurpose.DOCUMENT);

        assertThat(output.getOut())
                .contains("Lote 1/5 pronto (textos: 20/100, tempo: 34 s)")
                .contains("Lote 4/5 pronto (textos: 80/100, tempo: 34 s)")
                .contains("Lote 5/5 esperou 26 s pelo limite por minuto do provedor")
                .contains("Lote 5/5 pronto (textos: 100/100, tempo: 1 min)")
                .contains("Embeddings gerados (textos: 100, lotes: 5, tempo: 1 min, "
                        + "esperas pelo limite: 2, tempo esperando: 1 min)");
    }

    /**
     * Spec 007, RF5: cada espera pelo limite por minuto (a do {@code 429} e a
     * do limitador, as mesmas do teste acima) vai pro timer
     * {@code dka.embedding.rate.limit.wait}.
     */
    @Test
    void recordsEachRateLimitWait() {
        provider.failNext(rateLimited());

        service.embed(texts(100), EmbeddingPurpose.DOCUMENT);

        Timer waits = meters.get("dka.embedding.rate.limit.wait").timer();
        assertThat(waits.count()).isEqualTo(2);
        assertThat(waits.totalTime(TimeUnit.SECONDS)).isEqualTo(60);
    }

    /** A pergunta da busca: uma chamada só, sem esperar nem repetir. */
    @Test
    void queryIsOneCallWithoutWaitingOrRetrying() {
        float[] vector = service.embedQuery("como funciona trample?");

        assertThat(vector).hasSize(DIMENSIONS);
        assertThat(provider.calls()).containsExactly(List.of("como funciona trample?"));

        provider.failNext(rateLimited());
        assertThatThrownBy(() -> service.embedQuery("de novo")).isInstanceOf(EmbeddingRateLimitedException.class);
        assertThat(provider.calls()).hasSize(2);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void reportsTheProviderModel() {
        assertThat(service.model()).isEqualTo("fake");
    }

    private EmbeddingService service(Sleeper sleeper) {
        EmbeddingProperties properties = EmbeddingProperties.builder()
                .dimensions(DIMENSIONS)
                .batchSize(20)
                .requestsPerMinute(90)
                .tokensPerMinute(27_000)
                .maxRateLimitRetries(5)
                .build();
        return new EmbeddingService(provider, new EmbeddingRateLimiter(properties, clock, sleeper), properties, sleeper,
                clock, ObservationRegistry.NOOP, meters);
    }

    private static List<String> texts(int count) {
        return IntStream.range(0, count).mapToObj(i -> "texto " + i).toList();
    }

    private static EmbeddingRateLimitedException rateLimited() {
        return new EmbeddingRateLimitedException("Limite por minuto do provedor de embedding atingido", RETRY_AFTER);
    }

    private static EmbeddingUnavailableException unavailable() {
        return new EmbeddingUnavailableException("Provedor de embedding respondeu 503");
    }
}
