package com.domainknowledge.shared.service;

import java.time.Duration;

/**
 * Espera injetável, par do {@code Clock}: o código pede
 * {@code sleeper.sleep(...)} em vez de {@code Thread.sleep(...)}, e um teste
 * troca por um que só avança o relógio, sem esperar de verdade.
 *
 * <p>A espera é interrompível: no desligamento da aplicação, a thread sai na
 * hora com {@link InterruptedException}.
 */
@FunctionalInterface
public interface Sleeper {

    void sleep(Duration duration) throws InterruptedException;
}
