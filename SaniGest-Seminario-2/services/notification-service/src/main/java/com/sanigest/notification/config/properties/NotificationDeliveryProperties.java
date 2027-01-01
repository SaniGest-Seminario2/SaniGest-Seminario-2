package com.sanigest.notification.config.properties;

import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Delivery Worker ({@code notification.delivery.*}). It is validated on startup: an inconsistent configuration prevents
 * starting the service instead of delivering with degraded guarantees. {@code NotificationDeliveryConfiguration} checks
 * the lease's compatibility with the SMTP timeouts ({@code spring.mail.properties.mail.smtp.*}).
 *
 * @param enabled                {@code false} by default: no worker or scheduler until it is explicitly enabled
 *                               (compose.yml enables it in development). Kafka and Inbox work the same.
 * @param pollInterval           wait between the end of one round and the start of the next (fixed delay)
 * @param batchSize              maximum notifications claimed per round; it never exceeds the free capacity
 * @param maxConcurrency         simultaneous deliveries per instance (executor threads and SMTP connections)
 * @param leaseDuration validity of a claim; once it expires it is recovered depending on whether sending had started
 * @param maxAttempts            maximum claims per notification before FAILED
 * @param initialBackoff         base wait of the first retry
 * @param maxBackoff             maximum wait between retries
 * @param retryAmbiguousDelivery {@code false}: an ambiguous SMTP result ends as DELIVERY_UNKNOWN (it prioritizes not
 * duplicating, at the cost that the email may not have arrived). {@code true} retries it (it may
 *                               duplicate the invitation email).
 * @param shutdownTimeout        maximum wait, on shutdown, for the deliveries in progress
 * @param cleanupEnabled         periodic cleanup of the withdrawn encrypted material (independent of the worker)
 * @param cleanupInterval        wait between cleanup rounds
 * @param cleanupBatchSize       maximum payloads cleaned per round
 */
@ConfigurationProperties("notification.delivery")
public record NotificationDeliveryProperties(
    @DefaultValue("false") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("20") int batchSize,
    @DefaultValue("3") int maxConcurrency,
    @DefaultValue("2m") Duration leaseDuration,
    @DefaultValue("5") int maxAttempts,
    @DefaultValue("5s") Duration initialBackoff,
    @DefaultValue("5m") Duration maxBackoff,
    @DefaultValue("false") boolean retryAmbiguousDelivery,
    @DefaultValue("15s") Duration shutdownTimeout,
    @DefaultValue("true") boolean cleanupEnabled,
    @DefaultValue("5m") Duration cleanupInterval,
    @DefaultValue("100") int cleanupBatchSize
) {

    public static final int MAX_BATCH_SIZE = 200;
    /** Simultaneous SMTP connections and transactions per instance: it also bounds the PostgreSQL pool used. */
    public static final int MAX_CONCURRENCY = 16;
    public static final int MAX_ATTEMPTS = 20;
    public static final int MAX_CLEANUP_BATCH_SIZE = 1000;
    /** Minimum margin of the lease: the slowest possible SMTP send fits twice. */
    public static final int LEASE_SAFETY_FACTOR = 2;

    public NotificationDeliveryProperties {
        requirePositive(pollInterval, "poll-interval");
        requirePositive(leaseDuration, "lease-duration");
        requirePositive(initialBackoff, "initial-backoff");
        requirePositive(maxBackoff, "max-backoff");
        requirePositive(shutdownTimeout, "shutdown-timeout");
        requirePositive(cleanupInterval, "cleanup-interval");
        requireRange(batchSize, 1, MAX_BATCH_SIZE, "batch-size");
        requireRange(maxConcurrency, 1, MAX_CONCURRENCY, "max-concurrency");
        requireRange(maxAttempts, 1, MAX_ATTEMPTS, "max-attempts");
        requireRange(cleanupBatchSize, 1, MAX_CLEANUP_BATCH_SIZE, "cleanup-batch-size");
        if (maxBackoff.compareTo(initialBackoff) < 0) {
            throw invalidProperty("max-backoff must be greater than or equal to initial-backoff");
        }
        // On shutdown, the deliveries in progress must be able to finish before their lease expires.
        if (shutdownTimeout.compareTo(leaseDuration) >= 0) {
            throw invalidProperty("shutdown-timeout must be less than lease-duration");
        }
    }

    /**
     * Notifications that can be claimed now: never more than the executor's free slots, so that each one starts being
     * processed immediately and its lease does not expire while waiting its turn.
     */
    public int claimLimit(int freeSlots) {
        return Math.max(0, Math.min(batchSize, freeSlots));
    }

    /**
     * Checks that the lease covers {@value #LEASE_SAFETY_FACTOR} times the worst case of an SMTP send (connection + read
     * + write). The lease does not replace those timeouts: it only has to be longer than them.
     */
    public void requireLeaseCovers(Duration smtpWorstCase) {
        Objects.requireNonNull(smtpWorstCase, "smtpWorstCase");
        if (leaseDuration.compareTo(smtpWorstCase.multipliedBy(LEASE_SAFETY_FACTOR)) < 0) {
            throw invalidProperty("lease-duration must be at least " + LEASE_SAFETY_FACTOR
                + " times the sum of the SMTP timeouts (" + smtpWorstCase + ")");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw invalidProperty(name + " must be positive");
        }
    }

    private static void requireRange(int value, int min, int max, String name) {
        if (value < min || value > max) {
            throw invalidProperty(name + " must be between " + min + " and " + max);
        }
    }

    private static IllegalArgumentException invalidProperty(String message) {
        return new IllegalArgumentException("notification.delivery." + message);
    }
}
