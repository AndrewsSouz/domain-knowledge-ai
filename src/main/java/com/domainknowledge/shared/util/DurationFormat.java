package com.domainknowledge.shared.util;

import java.time.Duration;

/**
 * Duração legível no log: {@code 850 ms}, {@code 41 s}, {@code 9 min 12 s},
 * {@code 2 h 5 min}, {@code 7 d}. A partir de uma hora, os segundos saem; a
 * partir de um dia, os minutos.
 */
public final class DurationFormat {

    private DurationFormat() {
    }

    public static String format(Duration duration) {
        if (duration.compareTo(Duration.ofSeconds(1)) < 0) {
            return duration.toMillis() + " ms";
        }
        if (duration.compareTo(Duration.ofMinutes(1)) < 0) {
            return duration.toSeconds() + " s";
        }
        if (duration.compareTo(Duration.ofHours(1)) < 0) {
            return join(duration.toMinutes(), "min", duration.toSecondsPart(), "s");
        }
        if (duration.compareTo(Duration.ofDays(1)) < 0) {
            return join(duration.toHours(), "h", duration.toMinutesPart(), "min");
        }
        return join(duration.toDays(), "d", duration.toHoursPart(), "h");
    }

    private static String join(long whole, String wholeUnit, long rest, String restUnit) {
        return rest == 0 ? whole + " " + wholeUnit : "%d %s %d %s".formatted(whole, wholeUnit, rest, restUnit);
    }
}
