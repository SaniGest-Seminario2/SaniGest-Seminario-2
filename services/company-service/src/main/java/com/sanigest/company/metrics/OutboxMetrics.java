package com.sanigest.company.metrics;

import java.time.Duration;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/**
 * Métricas del publicador. Solo etiquetas de baja cardinalidad ({@code reason}, {@code outcome}); nunca
 * eventId, correo, companyId ni invitationId.
 */
@Component
public class OutboxMetrics {

    public static final String CLAIMED = "sanigest.outbox.claimed";
    public static final String LEASE_EXPIRED = "sanigest.outbox.lease.expired";
    public static final String PROCESSING_STALE = "sanigest.outbox.processing.stale";
    public static final String PUBLISH_SUCCESS = "sanigest.outbox.publish.success";
    public static final String PUBLISH_RETRY = "sanigest.outbox.publish.retry";
    public static final String PUBLISH_FAILURE = "sanigest.outbox.publish.failure";
    public static final String CLAIM_STALE = "sanigest.outbox.claim.stale";
    public static final String PUBLISH_DURATION = "sanigest.outbox.publish.duration";

    private final MeterRegistry registry;
    private final Counter claimed;
    private final Counter leaseExpired;
    private final Counter processingStale;
    private final Counter success;
    private final Counter claimStale;

    public OutboxMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.claimed = Counter.builder(CLAIMED).description("Eventos reclamados para publicar").register(registry);
        this.leaseExpired = Counter.builder(LEASE_EXPIRED)
            .description("Eventos PROCESSING con lease vencido reclamados de nuevo").register(registry);
        this.processingStale = Counter.builder(PROCESSING_STALE)
            .description("Eventos PROCESSING con lease vencido y sin intentos restantes, pasados a FAILED").register(registry);
        this.success = Counter.builder(PUBLISH_SUCCESS).description("Publicaciones confirmadas por Kafka").register(registry);
        this.claimStale = Counter.builder(CLAIM_STALE)
            .description("Resultados descartados porque la reclamación ya no era la vigente").register(registry);
    }

    public void claimed(int count, int reclaimedAfterExpiry) {
        claimed.increment(count);
        leaseExpired.increment(reclaimedAfterExpiry);
    }

    public void processingStale(int count) {
        processingStale.increment(count);
    }

    public void published() {
        success.increment();
    }

    public void retried(String reason) {
        registry.counter(PUBLISH_RETRY, "reason", tag(reason)).increment();
    }

    public void failed(String reason) {
        registry.counter(PUBLISH_FAILURE, "reason", tag(reason)).increment();
    }

    public void staleClaim() {
        claimStale.increment();
    }

    public void publishDuration(Duration duration, String outcome) {
        Timer.builder(PUBLISH_DURATION).tag("outcome", outcome).register(registry).record(duration);
    }

    /** Solo el código, sin el detalle tras ':' (nombre de clase), para acotar la cardinalidad. */
    public static String tag(String reason) {
        int separator = reason.indexOf(':');
        return separator < 0 ? reason : reason.substring(0, separator);
    }
}
