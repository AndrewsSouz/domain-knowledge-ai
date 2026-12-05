package com.domainknowledge.shared.config;

import com.domainknowledge.shared.service.ShutdownAwareSleeper;
import com.domainknowledge.shared.service.Sleeper;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Tempo injetável: o código pede {@code clock.instant()} em vez de
 * {@code Instant.now()}, e {@code sleeper.sleep(...)} em vez de
 * {@code Thread.sleep(...)}. Um teste troca os dois e controla o tempo.
 */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Acorda no desligamento: nenhuma espera segura a aplicação de parar. */
    @Bean
    Sleeper sleeper() {
        return new ShutdownAwareSleeper();
    }
}
