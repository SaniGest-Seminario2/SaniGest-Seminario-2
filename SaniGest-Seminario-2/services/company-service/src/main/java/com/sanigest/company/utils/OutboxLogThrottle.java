package com.sanigest.company.utils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;

/**
 * Limits the publisher's repetitive logs: during a prolonged broker outage, each key is logged at most once
 * per interval, stating how many repetitions were skipped. The metrics keep counting every occurrence.
 */
public final class OutboxLogThrottle {

    private final Duration interval;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public OutboxLogThrottle(Duration interval, Clock clock) {
        this.interval = interval;
        this.clock = clock;
    }

    public void warn(Logger log, String key, String message, Object... args) {
        Integer suppressed = admit(key);
        if (suppressed != null) {
            log.warn(message + suppressedSuffix(suppressed), args);
        }
    }

    public void error(Logger log, String key, String message, Object... args) {
        Integer suppressed = admit(key);
        if (suppressed != null) {
            log.error(message + suppressedSuffix(suppressed), args);
        }
    }

    /** {@code null} if it must be skipped; otherwise, how many repetitions were skipped since the last log. */
    public Integer admit(String key) {
        Instant now = clock.instant();
        int[] result = {-1};
        windows.compute(key, (k, window) -> {
            if (window == null || !now.isBefore(window.since.plus(interval))) {
                result[0] = window == null ? 0 : window.suppressed;
                return new Window(now, 0);
            }
            return new Window(window.since, window.suppressed + 1);
        });
        return result[0] < 0 ? null : result[0];
    }

    private static String suppressedSuffix(int suppressed) {
        return suppressed == 0 ? "" : " [" + suppressed + " repeticiones omitidas]";
    }

    private record Window(Instant since, int suppressed) {}
}
