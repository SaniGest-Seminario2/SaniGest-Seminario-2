package com.sanigest.notification.service;

import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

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
import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.policy.NotificationRetryPolicy;

/**
 * Reclama notificaciones y recupera reclamaciones abandonadas, cada operación en una transacción corta que termina
 * <b>antes</b> de cualquier descifrado, renderizado o comunicación SMTP. No renderiza, no descifra y no habla con
 * Mailpit.
 * <p>
 * Cada proceso tiene un {@code workerId} identificable (host, PID y sufijo aleatorio) y cada reclamación un
 * {@code claimId} nuevo generado por PostgreSQL. {@code lockedBy} es solo informativo: la protección frente a resultados
 * obsoletos es el {@code claimId} (fencing token).
 */
@Service
public class NotificationClaimService {

    private static final Logger log = LoggerFactory.getLogger(NotificationClaimService.class);

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final NotificationDeliveryProperties properties;
    private final NotificationDeliveryMetrics metrics;
    private final Clock clock;
    private final String workerId;

    @Autowired
    public NotificationClaimService(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                    NotificationDeliveryProperties properties, NotificationDeliveryMetrics metrics,
                                    Clock clock) {
        this(notifications, payloads, properties, metrics, clock, newWorkerId());
    }

    public NotificationClaimService(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                    NotificationDeliveryProperties properties, NotificationDeliveryMetrics metrics,
                                    Clock clock, String workerId) {
        this.notifications = notifications;
        this.payloads = payloads;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
        if (workerId == null || workerId.isBlank() || workerId.length() > Notification.LOCKED_BY_MAX) {
            throw new IllegalArgumentException("workerId no es válido");
        }
        this.workerId = workerId;
    }

    /**
     * Reclama hasta {@code limit} notificaciones. Al volver, la transacción ya está confirmada: están PROCESSING con
     * lease, {@code claimId} nuevo y {@code attempts} incrementado. El llamador debe limitar {@code limit} a su capacidad
     * libre ({@link NotificationDeliveryProperties#claimLimit}).
     */
    @Transactional
    public List<ClaimedNotification> claimAvailableNotifications(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        Instant now = now();
        List<ClaimedNotification> claimed = notifications.claim(
            workerId, now, now.plus(properties.leaseDuration()), properties.maxAttempts(), limit);
        if (!claimed.isEmpty()) {
            int reclaimed = (int) claimed.stream().filter(ClaimedNotification::reclaimedAfterLeaseExpiry).count();
            metrics.claimed(claimed.size());
            metrics.leaseExpired("RECLAIMED", reclaimed);
            if (reclaimed > 0) {
                log.warn("Delivery: {} notificaciones recuperadas tras vencer su lease antes de iniciar SMTP", reclaimed);
            }
            log.debug("Delivery: {} notificaciones reclamadas por {}", claimed.size(), workerId);
        }
        return claimed;
    }

    /**
     * Recupera, en un lote acotado, las reclamaciones abandonadas y las notificaciones que ya no pueden enviarse:
     * <ol>
     *   <li>Lease vencido <b>después</b> de iniciar SMTP → DELIVERY_UNKNOWN (o PENDING si
     *       {@code retry-ambiguous-delivery=true}). Nunca se asume que el correo no llegó.</li>
     *   <li>Vencidas sin envío ambiguo (PENDING, o PROCESSING abandonada antes de SMTP) → EXPIRED, y se elimina su
     *       material cifrado en esta misma transacción.</li>
     *   <li>Sin intentos restantes (PENDING vencida, o PROCESSING abandonada antes de SMTP) → FAILED.</li>
     * </ol>
     * Las PROCESSING abandonadas antes de SMTP, vigentes y con intentos restantes no se tocan aquí: las vuelve a reclamar
     * {@link #claimAvailableNotifications} con un {@code claimId} nuevo. Ninguna fila queda indefinidamente PROCESSING.
     */
    @Transactional
    public RecoveryResult recoverAbandoned() {
        Instant now = now();
        int limit = properties.batchSize();
        int requeued = properties.retryAmbiguousDelivery()
            ? notifications.requeueAbandonedDeliveries(now, properties.maxAttempts(), limit) : 0;
        int unknown = notifications.markAbandonedDeliveriesUnknown(now, limit);
        List<UUID> expired = notifications.expireUndelivered(now, limit);
        int cleared = payloads.clearProtectedDataOf(expired, now);
        List<NotificationStatus> failed = notifications.failExhausted(now, properties.maxAttempts(), limit);
        int failedStale = (int) failed.stream().filter(NotificationStatus.PROCESSING::equals).count();

        metrics.leaseExpired("REQUEUED", requeued);
        metrics.leaseExpired("UNKNOWN", unknown);
        metrics.leaseExpired("FAILED", failedStale);
        metrics.expired("RECOVERY", expired.size());
        metrics.payloadCleanup(cleared);
        for (NotificationStatus previous : failed) {
            metrics.failed(previous == NotificationStatus.PROCESSING ? "LEASE_EXPIRED_MAX_ATTEMPTS"
                : NotificationRetryPolicy.MAX_ATTEMPTS_EXCEEDED);
        }
        if (unknown > 0) {
            log.error("Delivery: {} notificaciones en DELIVERY_UNKNOWN: su lease venció después de iniciar SMTP; el "
                + "correo pudo enviarse y no se reenvía automáticamente", unknown);
        }
        if (requeued > 0) {
            log.warn("Delivery: {} entregas ambiguas reprogramadas (retry-ambiguous-delivery=true; posible duplicado)", requeued);
        }
        if (!failed.isEmpty()) {
            log.error("Delivery: {} notificaciones en FAILED por agotar sus intentos ({} con lease vencido)",
                failed.size(), failedStale);
        }
        if (!expired.isEmpty()) {
            log.info("Delivery: {} notificaciones vencidas antes de enviarse pasaron a EXPIRED", expired.size());
        }
        return new RecoveryResult(requeued, unknown, expired.size(), failed.size());
    }

    /** Resultado de una ronda de recuperación (conteos; sin identificadores). */
    public record RecoveryResult(int requeued, int unknown, int expired, int failed) {}

    public String workerId() {
        return workerId;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** Único por ejecución del proceso: host (o contenedor), PID y un sufijo aleatorio. */
    static String newWorkerId() {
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
