package com.domainknowledge.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class DurationFormatTest {

    @Test
    void underASecondInMilliseconds() {
        assertThat(DurationFormat.format(Duration.ofMillis(850))).isEqualTo("850 ms");
    }

    @Test
    void underAMinuteInSeconds() {
        assertThat(DurationFormat.format(Duration.ofMillis(41_700))).isEqualTo("41 s");
    }

    @Test
    void minutesAndSeconds() {
        assertThat(DurationFormat.format(Duration.ofSeconds(552))).isEqualTo("9 min 12 s");
    }

    @Test
    void wholeMinutesWithoutSeconds() {
        assertThat(DurationFormat.format(Duration.ofMinutes(2))).isEqualTo("2 min");
    }
}
