package com.domainknowledge.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;

/** A cadeia de causas usada pelos tradutores de erro (revisão da fatia 7, R12). */
class CausesTest {

    @Test
    void chainGoesFromTheOutermostToTheRoot() {
        IOException root = new IOException("disco");
        UncheckedIOException middle = new UncheckedIOException(root);
        IllegalStateException outer = new IllegalStateException("falhou", middle);

        assertThat(Causes.chain(outer)).containsExactly(outer, middle, root);
    }

    @Test
    void findReturnsTheFirstOfTheType() {
        IOException root = new IOException("disco");
        IllegalStateException outer = new IllegalStateException(new UncheckedIOException(root));

        assertThat(Causes.find(outer, IOException.class)).containsSame(root);
        assertThat(Causes.find(outer, RuntimeException.class)).containsSame(outer);
        assertThat(Causes.find(outer, InterruptedException.class)).isEmpty();
    }

    /** Uma causa que aponta pra cima não prende o laço: a cadeia para no teto. */
    @Test
    void circularChainStopsAtTheLimit() {
        IllegalStateException first = new IllegalStateException("primeira");
        IllegalArgumentException second = new IllegalArgumentException("segunda", first);
        first.initCause(second);

        assertThat(Causes.chain(first)).hasSize(20);
    }
}
