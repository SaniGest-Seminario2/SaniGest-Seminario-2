package com.sanigest.company.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.config.OutboxPublisherProperties;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.entity.OutboxEvent;
import com.sanigest.company.enums.OutboxStatus;
import com.sanigest.company.repository.OutboxEventRepository;
import com.sanigest.company.metrics.OutboxMetrics;
import com.sanigest.company.policy.OutboxRetryPolicy;

/**
 * Reclama eventos en una transacción corta que termina antes de publicar en Kafka. Solo reclama; no publica.
 * <p>
 * En la misma transacción pasa a FAILED los eventos vencidos que ya agotaron sus intentos (incluidos los
 * PROCESSING con lease expirado), para que ninguno quede bloqueado indefinidamente.
 */
@Service
public class OutboxClaimService {

    private static final Logger log = LoggerFactory.getLogger(OutboxClaimService.class);

    private final OutboxEventRepository repository;
    private final OutboxPublisherProperties properties;
    private final OutboxMetrics metrics;
    private final Clock clock;
    private final String workerId;

    @Autowired
    public OutboxClaimService(OutboxEventRepository repository, OutboxPublisherProperties properties,
                              OutboxMetrics metrics, Clock clock) {
        this(repository, properties, metrics, clock, newWorkerId());
    }

    OutboxClaimService(OutboxEventRepository repository, OutboxPublisherProperties properties,
                       OutboxMetrics metrics, Clock clock, String workerId) {
        this.repository = repository;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        if (workerId == null || workerId.isBlank() || workerId.length() > OutboxEvent.LOCKED_BY_MAX) {
            throw new IllegalArgumentException("workerId no es válido");
        }
        this.workerId = workerId;
    }

    /**
     * Reclama hasta {@code limit} eventos. Al volver, la transacción ya está confirmada: los eventos están en
     * PROCESSING con lease, {@code claimId} nuevo y {@code attempts} incrementado.
     */
    @Transactional
    public List<OutboxClaimedEvent> claimAvailableEvents(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        failExhausted(now, limit);
        List<OutboxClaimedEvent> claimed = repository.claim(
            workerId, now, now.plus(properties.leaseDuration()), properties.maxAttempts(), limit);
        if (!claimed.isEmpty()) {
            int reclaimed = (int) claimed.stream().filter(OutboxClaimedEvent::reclaimedAfterExpiry).count();
            metrics.claimed(claimed.size(), reclaimed);
            if (reclaimed > 0) {
                log.warn("Outbox: {} eventos recuperados tras vencer su lease (posible publicación duplicada)", reclaimed);
            }
            log.debug("Outbox: {} eventos reclamados por {}", claimed.size(), workerId);
        }
        return claimed;
    }

    private void failExhausted(Instant now, int limit) {
        List<OutboxStatus> previous = repository.failExhausted(now, properties.maxAttempts(), limit);
        if (previous.isEmpty()) {
            return;
        }
        int stale = (int) previous.stream().filter(OutboxStatus.PROCESSING::equals).count();
        metrics.processingStale(stale);
        for (OutboxStatus status : previous) {
            metrics.failed(status == OutboxStatus.PROCESSING ? "LEASE_EXPIRED_MAX_ATTEMPTS" : OutboxRetryPolicy.MAX_ATTEMPTS_EXCEEDED);
        }
        log.error("Outbox: {} eventos pasados a FAILED por agotar sus intentos ({} con lease vencido); requieren revisión",
            previous.size(), stale);
    }

    public String workerId() {
        return workerId;
    }

    /** Único por ejecución del proceso: host (o contenedor), PID y un sufijo aleatorio. */
    public static String newWorkerId() {
        String host = System.getenv().getOrDefault("HOSTNAME", "local").replaceAll("[^A-Za-z0-9._-]", "");
        if (host.isEmpty()) {
            host = "local";
        }
        if (host.length() > 40) {
            host = host.substring(0, 40);
        }
        return host + "-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
