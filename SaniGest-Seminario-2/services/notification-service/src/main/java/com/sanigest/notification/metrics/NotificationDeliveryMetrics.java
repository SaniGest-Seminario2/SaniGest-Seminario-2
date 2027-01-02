package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;

/**
 * Metrics of the Delivery Worker. Bounded labels: {@code reason} (error code without the detail after {@code :}),
 * {@code outcome} and {@code source}. Never email, notificationId, eventId, invitationId, claimId, Message-ID or
 * company.
 * <ul>
 *   <li>{@code sanigest.notification.delivery.claimed} and {@code .lease.expired{outcome}}</li>
 *   <li>{@code sanigest.notification.delivery.sent}: accepted by the SMTP server (in development, Mailpit). It is not
 *       delivery to a real mailbox.</li>
 *   <li>{@code .retry{reason}}, {@code .failed{reason}}, {@code .expired{source}}, {@code .unknown{reason}}</li>
 *   <li>{@code .stale}: results discarded because the claim was no longer the current one</li>
 *   <li>{@code .duration{outcome}}</li>
 *   <li>{@code sanigest.notification.payload.cleanup}: payloads whose encrypted material was deleted</li>
 * </ul>
 * Capacity ({@code .in_flight}, {@code .capacity}) is published as a gauge from the worker, without queries to
 * PostgreSQL.
 */
@Component
public class NotificationDeliveryMetrics {

    public static final String PREFIX = "sanigest.notification.delivery.";

    private final MeterRegistry registry;
    private final Counter claimed;
    private final Counter sent;
    private final Counter stale;
    private final Counter cleanup;

    public NotificationDeliveryMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.claimed = Counter.builder(PREFIX + "claimed").description("Notifications claimed for delivery")
            .register(registry);
        this.sent = Counter.builder(PREFIX + "sent")
            .description("Notifications accepted by the SMTP server (in CAPTURE: captured by Mailpit)")
            .register(registry);
        this.stale = Counter.builder(PREFIX + "stale")
            .description("Results discarded because the claim was no longer the current one").register(registry);
        this.cleanup = Counter.builder("sanigest.notification.payload.cleanup")
            .description("Payloads whose encrypted material was removed").register(registry);
    }

    public MeterRegistry registry() {
        return registry;
    }

    public void recordClaimed(int count) {
        claimed.increment(count);
    }

    /** Abandoned claims resolved: {@code RECLAIMED}, {@code UNKNOWN}, {@code REQUEUED}, {@code EXPIRED}, {@code FAILED}. */
    public void leaseExpired(String outcome, int count) {
        if (count > 0) {
            registry.counter(PREFIX + "lease.expired", "outcome", outcome).increment(count);
        }
    }

    public void recordSent() {
        sent.increment();
    }

    public void recordRetry(String code) {
        registry.counter(PREFIX + "retry", "reason", safeTag(code)).increment();
    }

    public void recordFailure(String code) {
        registry.counter(PREFIX + "failed", "reason", safeTag(code)).increment();
    }

    /** {@code source}: {@code WORKER} (before sending) or {@code RECOVERY} (sweep of expired ones). */
    public void recordExpired(String source, int count) {
        if (count > 0) {
            registry.counter(PREFIX + "expired", "source", source).increment(count);
        }
    }

    public void recordUnknown(String code) {
        registry.counter(PREFIX + "unknown", "reason", safeTag(code)).increment();
    }

    public void recordStale() {
        stale.increment();
    }

    public void payloadCleanup(int count) {
        cleanup.increment(count);
    }

    public void recordDuration(String outcome, Duration duration) {
        Timer.builder(PREFIX + "duration").description("Duration of processing a claimed notification")
            .tag("outcome", outcome).register(registry).record(duration);
    }

    /** Only the code, without the detail after ':' (decryption reason or class), to bound the cardinality. */
    public static String safeTag(String code) {
        int separator = code.indexOf(':');
        return separator < 0 ? code : code.substring(0, separator);
    }
}
