package com.sanigest.notification.service;

import com.sanigest.notification.config.NotificationDeliveryProperties;
import com.sanigest.notification.repository.NotificationPayloadRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;

/**
 * Elimina, por lotes acotados, el material cifrado ({@code protected_data}) que ya no puede necesitarse: notificaciones
 * SENT, EXPIRED o CANCELLED, y cualquier otra cuya invitación venció (FAILED, DELIVERY_UNKNOWN, PENDING sin procesar o
 * PROCESSING abandonada). Así ningún token cifrado se conserva indefinidamente.
 * <p>
 * <b>No</b> elimina notificaciones, {@code InboxEvent} (deduplicación de redeliveries y replays), historial de entrega
 * ni {@code template_data}; no modifica la retención de Kafka ni del Outbox de Company Service. Borrar la columna no
 * borra copias en backups, Kafka, Mailpit ni Company DB. No es una plataforma de retención general.
 */
@Service
public class NotificationPayloadCleanupService {

    private static final Logger log = LoggerFactory.getLogger(NotificationPayloadCleanupService.class);

    private final NotificationPayloadRepository payloads;
    private final NotificationDeliveryProperties properties;
    private final NotificationDeliveryMetrics metrics;
    private final Clock clock;

    public NotificationPayloadCleanupService(NotificationPayloadRepository payloads,
                                             NotificationDeliveryProperties properties,
                                             NotificationDeliveryMetrics metrics, Clock clock) {
        this.payloads = payloads;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Una ronda, en una transacción corta. @return payloads limpiados */
    @Transactional
    public int clearRetiredSecrets() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int cleared = payloads.clearRetiredProtectedData(now, properties.cleanupBatchSize());
        if (cleared > 0) {
            metrics.payloadCleanup(cleared);
            log.info("Delivery: material cifrado eliminado de {} payloads retirados", cleared);
        }
        return cleared;
    }
}
