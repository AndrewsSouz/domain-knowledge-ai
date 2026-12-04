package com.domainknowledge.shared.util;

import java.time.Duration;

/** Duração pra gente ler no log: {@code 850 ms}, {@code 41 s}, {@code 9 min 12 s}. */
public final class DurationFormat {

    private DurationFormat() {
    }

    public static String format(Duration duration) {
        if (duration.compareTo(Duration.ofSeconds(1)) < 0) {
            return duration.toMillis() + " ms";
        }
        long seconds = duration.toSeconds();
        if (seconds < 60) {
            return seconds + " s";
        }
        long minutes = seconds / 60;
        long rest = seconds % 60;
        return rest == 0 ? minutes + " min" : "%d min %d s".formatted(minutes, rest);
    }
}
