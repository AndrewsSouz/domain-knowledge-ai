package com.domainknowledge.infrastructure.ai.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.domainknowledge.infrastructure.ai.config.EmbeddingProperties;
import com.domainknowledge.shared.service.Sleeper;
import com.domainknowledge.support.ManualClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Janela de 60 s com 90 requisições e 27 mil tokens, relógio controlado (spec 002, RF7). */
class EmbeddingRateLimiterTest {

    private final ManualClock clock = new ManualClock(Instant.parse("2026-12-03T12:00:00Z"));
    private final List<Duration> sleeps = new ArrayList<>();
    /** "Dormir" só avança o relógio. */
    private final Sleeper sleeper = duration -> {
        sleeps.add(duration);
        clock.advance(duration);
    };
    private final EmbeddingRateLimiter limiter = new EmbeddingRateLimiter(properties(), clock, sleeper);

    @Test
    void passesWithoutWaitingWhileWithinTheLimits() throws InterruptedException {
        assertThat(limiter.acquire(20, 10_000)).isZero();
        assertThat(limiter.acquire(20, 10_000)).isZero();
        assertThat(limiter.acquire(50, 7_000)).isZero();

        assertThat(sleeps).isEmpty();
    }

    @Test
    void waitsWhenTheRequestsWouldPassTheLimit() throws InterruptedException {
        limiter.acquire(60, 100);
        clock.advance(Duration.ofSeconds(10));

        // 60 + 40 > 90: espera o primeiro pedido sair da janela, 50 s depois.
        assertThat(limiter.acquire(40, 100)).isEqualTo(Duration.ofSeconds(50));
        assertThat(sleeps).containsExactly(Duration.ofSeconds(50));
    }

    @Test
    void waitsWhenTheTokensWouldPassTheLimit() throws InterruptedException {
        limiter.acquire(1, 20_000);

        assertThat(limiter.acquire(1, 10_000)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void waitsOnlyUntilEnoughOldUsageLeavesTheWindow() throws InterruptedException {
        limiter.acquire(30, 100);
        clock.advance(Duration.ofSeconds(20));
        limiter.acquire(30, 100);
        clock.advance(Duration.ofSeconds(20));
        limiter.acquire(30, 100);
        clock.advance(Duration.ofSeconds(5));

        // Cheio (90). Basta o primeiro sair (em 60 s, ou seja, daqui a 15 s);
        // não precisa esperar o segundo.
        assertThat(limiter.acquire(30, 100)).isEqualTo(Duration.ofSeconds(15));
    }

    @Test
    void usageLeavesTheWindowAfterOneMinute() throws InterruptedException {
        limiter.acquire(90, 27_000);
        clock.advance(Duration.ofSeconds(60));

        assertThat(limiter.acquire(90, 27_000)).isZero();
    }

    @Test
    void requestBiggerThanTheLimitPassesWithAnEmptyWindow() throws InterruptedException {
        // Esperar não faria caber; travar pra sempre seria pior.
        assertThat(limiter.acquire(1, 40_000)).isZero();

        assertThat(limiter.acquire(1, 1)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void waitingStopsRightAwayWhenTheThreadIsInterrupted() throws Exception {
        // Espera de verdade, sem avançar o relógio: só a interrupção tira a thread dali.
        EmbeddingRateLimiter realSleep = new EmbeddingRateLimiter(properties(), clock, Thread::sleep);
        realSleep.acquire(90, 100);
        CompletableFuture<Thread> waiting = new CompletableFuture<>();
        CompletableFuture<Void> result = CompletableFuture.runAsync(() -> {
            waiting.complete(Thread.currentThread());
            try {
                realSleep.acquire(1, 1);
            } catch (InterruptedException e) {
                throw new IllegalStateException("interrompida", e);
            }
        });

        waiting.get(1, TimeUnit.SECONDS).interrupt();

        assertThat(result).failsWithin(2, TimeUnit.SECONDS)
                .withThrowableOfType(ExecutionException.class)
                .havingRootCause()
                .isInstanceOf(InterruptedException.class);
    }

    private static EmbeddingProperties properties() {
        return EmbeddingProperties.builder()
                .dimensions(768)
                .batchSize(20)
                .requestsPerMinute(90)
                .tokensPerMinute(27_000)
                .maxRateLimitRetries(5)
                .build();
    }
}
