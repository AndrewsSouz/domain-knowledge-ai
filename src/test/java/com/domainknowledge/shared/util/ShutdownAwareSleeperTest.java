package com.domainknowledge.shared.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.ContextClosedEvent;

class ShutdownAwareSleeperTest {

    private final ShutdownAwareSleeper sleeper = new ShutdownAwareSleeper();

    @Test
    void sleepsTheWholeDuration() throws InterruptedException {
        long start = System.nanoTime();

        sleeper.sleep(Duration.ofMillis(50));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(50));
    }

    /** Uma espera de um minuto termina na hora quando a aplicação começa a desligar. */
    @Test
    void shutdownWakesAPendingSleep() throws Exception {
        CompletableFuture<Throwable> outcome = CompletableFuture.supplyAsync(() -> {
            try {
                sleeper.sleep(Duration.ofMinutes(1));
                return null;
            } catch (InterruptedException e) {
                return e;
            }
        });
        Thread.sleep(100);

        sleeper.onApplicationEvent(new ContextClosedEvent(mock(ApplicationContext.class)));

        assertThat(outcome.get(2, TimeUnit.SECONDS)).isInstanceOf(InterruptedException.class);
    }

    @Test
    void afterShutdownNoSleepStarts() {
        sleeper.onApplicationEvent(new ContextClosedEvent(mock(ApplicationContext.class)));

        assertThatThrownBy(() -> sleeper.sleep(Duration.ofMinutes(1))).isInstanceOf(InterruptedException.class);
    }
}
