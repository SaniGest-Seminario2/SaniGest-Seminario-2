package com.sanigest.notification.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

import org.springframework.stereotype.Component;
import com.sanigest.notification.enums.status.InboxProcessingResult;

/**
 * Metrics of the Inbox and of the consumer. Low-cardinality labels: {@code result}, {@code reason} (prefix of the
 * error code, before ':') and {@code exception} (simple name of the class). Never eventId, notificationId,
 * invitationId, companyId or emails.
 */
@Component
public class InboxMetrics {

    private final MeterRegistry registry;
    private final Counter received;
    private final Counter processed;
    private final Counter duplicate;
    private final Counter conflict;
    private final Counter notificationCreated;
    private final Counter notificationExpired;

    public InboxMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.received = Counter.builder("sanigest.inbox.events.received").description("Registros recibidos").register(registry);
        this.processed = Counter.builder("sanigest.inbox.events.processed").description("Eventos nuevos procesados").register(registry);
        this.duplicate = Counter.builder("sanigest.inbox.events.duplicate").description("Duplicates without effects").register(registry);
        this.conflict = Counter.builder("sanigest.inbox.events.conflict").description("Same eventId with different content").register(registry);
        this.notificationCreated = Counter.builder("sanigest.notification.created").description("Notificaciones PENDING creadas").register(registry);
        this.notificationExpired = Counter.builder("sanigest.notification.expired").description("Notifications recorded already expired").register(registry);
    }

    public void recordReceived() { received.increment(); }
    public void notificationCreated() { notificationCreated.increment(); }
    public void notificationExpired() { notificationExpired.increment(); }

    public void recordResult(InboxProcessingResult result, Duration duration) {
        switch (result) {
            case PROCESSED -> processed.increment();
            case DUPLICATE -> duplicate.increment();
            case CONFLICT -> conflict.increment();
            case REJECTED -> { }
        }
        Timer.builder("sanigest.inbox.processing.duration").tag("result", result.name()).register(registry).record(duration);
    }

    public void recordRejected(String errorCode) {
        Counter.builder("sanigest.inbox.events.rejected").description("Messages in quarantine")
            .tag("reason", reasonTag(errorCode)).register(registry).increment();
    }

    /** Transient failure: the offset is not committed and the record will be retried. */
    public void recordFailure(Throwable error) {
        Counter.builder("sanigest.inbox.processing.failure").description("Retryable processing failures")
            .tag("exception", error.getClass().getSimpleName()).register(registry).increment();
    }

    public static String reasonTag(String code) {
        int colon = code.indexOf(':');
        return colon < 0 ? code : code.substring(0, colon);
    }
}
