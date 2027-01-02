package com.sanigest.messaging.kafka.contract;

import java.time.Duration;
import java.util.Objects;

/**
 * Options of a {@link MessagingService#subscribeRecords} subscription.
 *
 * @param pollTimeout maximum wait of each {@code poll}; it also bounds how long the shutdown takes to be noticed
 * @param initialBackoff       first wait after a record's failure
 * @param maxBackoff           maximum wait; must be lower than {@code max.poll.interval.ms}
 * @param maxImmediateAttempts consecutive failures of the same record before considering the partition suspended
 * (logged at SEVERE level). It does not discard the record: it keeps
 *                             retrying with {@code maxBackoff}.
 * @param closeTimeout         maximum wait to finish the record in progress and close the consumer
 */
public record ConsumerOptions(
    Duration pollTimeout,
    Duration initialBackoff,
    Duration maxBackoff,
    int maxImmediateAttempts,
    Duration closeTimeout
) {
    public ConsumerOptions {
        requirePositive(pollTimeout, "pollTimeout");
        requirePositive(initialBackoff, "initialBackoff");
        requirePositive(maxBackoff, "maxBackoff");
        requirePositive(closeTimeout, "closeTimeout");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("maxBackoff must be greater than or equal to initialBackoff");
        }
        if (maxImmediateAttempts < 1) {
            throw new IllegalArgumentException("maxImmediateAttempts must be greater than zero");
        }
    }

    /** poll 500 ms, backoff 1 s to 30 s, 3 immediate attempts, close 10 s. */
    public static ConsumerOptions defaults() {
        return new ConsumerOptions(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(30), 3,
            Duration.ofSeconds(10));
    }

    private static void requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
