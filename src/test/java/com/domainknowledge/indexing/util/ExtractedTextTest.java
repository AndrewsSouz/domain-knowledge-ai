package com.domainknowledge.indexing.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Acabamento do texto extraído (spec 002, RF1; achado do Sonar na revisão da fatia 7). */
class ExtractedTextTest {

    @Test
    void spacesAtTheEndOfTheLinesGoAway() {
        assertThat(ExtractedText.tidy("Trample \t\nis a static ability.  \n")).isEqualTo("Trample\nis a static ability.");
    }

    @Test
    void atMostOneBlankLineBetweenParagraphs() {
        assertThat(ExtractedText.tidy("702.19. Trample\n\n\n  \n\n702.19a Trample is a static ability."))
                .isEqualTo("702.19. Trample\n\n702.19a Trample is a static ability.");
    }

    @Test
    void blankLinesAtTheEdgesGoAway() {
        assertThat(ExtractedText.tidy("\n\n  Rules\n\n")).isEqualTo("Rules");
        assertThat(ExtractedText.tidy("   ")).isEmpty();
    }

    @Test
    void spacesInsideTheLineStay() {
        assertThat(ExtractedText.tidy("a  b\tc")).isEqualTo("a  b\tc");
    }

    /**
     * Um arquivo enviado com uma sequência longa de espaços sem quebra de
     * linha. Com a regex de antes, 80 mil espaços levavam 34 s e o tempo
     * crescia com o quadrado do tamanho; com um milhão, a indexação ficaria
     * presa por horas.
     */
    @Test
    void longRunOfSpacesTakesLinearTime() {
        String text = "x" + " ".repeat(1_000_000) + "y\n";

        String tidy = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> ExtractedText.tidy(text));

        assertThat(tidy).hasSize(1_000_002);
    }
}
