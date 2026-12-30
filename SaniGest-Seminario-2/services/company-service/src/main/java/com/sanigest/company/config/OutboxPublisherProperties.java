package com.sanigest.company.config;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuration of the outbox publisher ({@code company.outbox.publisher.*}). It is validated on startup: an
 * inconsistent configuration prevents starting the service instead of publishing with degraded guarantees.
 *
 * @param enabled         turns the scheduler on; with {@code false} the events stay PENDING (useful in tests)
 * @param pollInterval    wait between the end of one round and the start of the next (fixed delay)
 * @param batchSize       maximum events claimed per round; it never exceeds the free capacity
 * @param maxConcurrency  simultaneous publications per instance (threads of the dedicated executor)
 * @param leaseDuration   validity of a claim; once it expires, another worker can recover the event
 * @param publishTimeout  maximum wait for Kafka's confirmation per event
 * @param maxAttempts     maximum claims per event before moving to FAILED
 * @param initialBackoff  base wait of the first retry
 * @param maxBackoff      maximum wait between retries
 * @param shutdownTimeout maximum wait, on shutdown, for the publications in progress
 */
@ConfigurationProperties("company.outbox.publisher")
public record OutboxPublisherProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("50") int batchSize,
    @DefaultValue("5") int maxConcurrency,
    @DefaultValue("2m") Duration leaseDuration,
    @DefaultValue("15s") Duration publishTimeout,
    @DefaultValue("10") int maxAttempts,
    @DefaultValue("5s") Duration initialBackoff,
    @DefaultValue("30m") Duration maxBackoff,
    @DefaultValue("5s") Duration shutdownTimeout
) {

    public static final int MAX_BATCH_SIZE = 500;
    public static final int MAX_CONCURRENCY = 64;
    public static final int MAX_ATTEMPTS = 100;

    public OutboxPublisherProperties {
        positive(pollInterval, "poll-interval");
        positive(leaseDuration, "lease-duration");
        positive(publishTimeout, "publish-timeout");
        positive(initialBackoff, "initial-backoff");
        positive(maxBackoff, "max-backoff");
        positive(shutdownTimeout, "shutdown-timeout");
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw invalid("batch-size must be between 1 and " + MAX_BATCH_SIZE);
        }
        if (maxConcurrency < 1 || maxConcurrency > MAX_CONCURRENCY) {
            throw invalid("max-concurrency must be between 1 and " + MAX_CONCURRENCY);
        }
        if (maxAttempts < 1 || maxAttempts > MAX_ATTEMPTS) {
            throw invalid("max-attempts must be between 1 and " + MAX_ATTEMPTS);
        }
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw invalid("max-backoff must be greater than or equal to initial-backoff");
        }
        // At most the free capacity is claimed and each event starts being published immediately, so the lease
        // only has to cover one publication plus the status update: twice the timeout is required.
        if (leaseDuration.compareTo(publishTimeout.multipliedBy(2)) < 0) {
            throw invalid("lease-duration must be at least twice publish-timeout");
        }
    }

    /** Events that can be claimed now, given the executor's free capacity. */
    public int claimLimit(int freeSlots) {
        return Math.max(0, Math.min(batchSize, freeSlots));
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw invalid(name + " must be positive");
        }
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("company.outbox.publisher." + message);
    }
}
