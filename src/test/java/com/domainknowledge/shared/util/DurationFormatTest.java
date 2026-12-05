package com.domainknowledge.shared.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Durações nos logs de tempo, espera e retenção (revisão da fatia 7, R16). */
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

    @Test
    void hoursAndMinutesWithoutSeconds() {
        assertThat(DurationFormat.format(Duration.ofSeconds(7_530))).isEqualTo("2 h 5 min");
        assertThat(DurationFormat.format(Duration.ofHours(12))).isEqualTo("12 h");
    }

    @Test
    void daysAndHoursWithoutMinutes() {
        assertThat(DurationFormat.format(Duration.ofDays(7))).isEqualTo("7 d");
        assertThat(DurationFormat.format(Duration.ofHours(30).plusMinutes(10))).isEqualTo("1 d 6 h");
    }
}
