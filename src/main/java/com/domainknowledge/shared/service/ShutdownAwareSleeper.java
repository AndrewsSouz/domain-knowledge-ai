package com.domainknowledge.shared.service;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.context.ApplicationListener;
import org.springframework.context.event.ContextClosedEvent;

/**
 * {@link Sleeper} que acorda quando a aplicação começa a desligar.
 *
 * <p>Ao parar, o Spring Kafka não interrompe a thread do listener: só marca o
 * container como parado e espera até 10 s ela terminar. Uma espera de até um
 * minuto pelo limite do provedor de embedding seguraria o desligamento e
 * deixaria o listener rodando com o resto da aplicação já fechado. Aqui, o
 * {@link ContextClosedEvent} (publicado antes de os containers pararem) acorda
 * toda espera em andamento com {@link InterruptedException}, e as seguintes
 * nem começam.
 */
public class ShutdownAwareSleeper implements Sleeper, ApplicationListener<ContextClosedEvent> {

    private final CountDownLatch closing = new CountDownLatch(1);

    @Override
    public void sleep(Duration duration) throws InterruptedException {
        if (closing.await(duration.toNanos(), TimeUnit.NANOSECONDS)) {
            throw new InterruptedException("A aplicação está desligando");
        }
    }

    @Override
    public void onApplicationEvent(ContextClosedEvent event) {
        closing.countDown();
    }
}
