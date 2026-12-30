package com.sanigest.notification.utils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;

/**
 * Limits the worker's repetitive logs (PostgreSQL down for many rounds): each key is logged at most once per interval,
 * stating how many repetitions were omitted. The metrics still count every occurrence.
 * Same behavior as Company Service's {@code OutboxLogThrottle} (no library is shared for ~40 lines).
 */
public final class DeliveryLogThrottle {

    private final Duration interval;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    public DeliveryLogThrottle(Duration interval, Clock clock) {
        this.interval = interval;
        this.clock = clock;
    }

    public void warn(Logger log, String key, String message, Object... args) {
        Integer suppressed = admit(key);
        if (suppressed != null) {
            log.warn(message + suffix(suppressed), args);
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

    private static String suffix(int suppressed) {
        return suppressed == 0 ? "" : " [" + suppressed + " repeticiones omitidas]";
    }

    private record Window(Instant since, int suppressed) {}
}
