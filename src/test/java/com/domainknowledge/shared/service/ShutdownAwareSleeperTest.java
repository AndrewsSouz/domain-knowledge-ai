package com.domainknowledge.shared.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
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

    /**
     * Uma espera de um minuto termina na hora quando a aplicação começa a desligar. O desligamento
     * só é disparado com a thread já dormindo ({@code TIMED_WAITING}); antes disso, a espera nem
     * começaria, e o caso seria o do {@link #afterShutdownNoSleepStarts()}.
     */
    @Test
    void shutdownWakesAPendingSleep() throws Exception {
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        Thread sleeping = new Thread(() -> {
            try {
                sleeper.sleep(Duration.ofMinutes(1));
                outcome.complete(null);
            } catch (InterruptedException e) {
                outcome.complete(e);
            }
        });
        sleeping.start();
        await().atMost(Duration.ofSeconds(2)).until(() -> sleeping.getState() == Thread.State.TIMED_WAITING);

        sleeper.onApplicationEvent(new ContextClosedEvent(mock(ApplicationContext.class)));

        assertThat(outcome.get(2, TimeUnit.SECONDS)).isInstanceOf(InterruptedException.class);
    }

    @Test
    void afterShutdownNoSleepStarts() {
        sleeper.onApplicationEvent(new ContextClosedEvent(mock(ApplicationContext.class)));

        assertThatThrownBy(() -> sleeper.sleep(Duration.ofMinutes(1))).isInstanceOf(InterruptedException.class);
    }
}
