package com.sanigest.notification.service;

import com.sanigest.notification.config.properties.NotificationDeliveryProperties;
import com.sanigest.notification.metrics.NotificationDeliveryMetrics;
import com.sanigest.notification.repository.NotificationPayloadRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes, in bounded batches, the encrypted material ({@code protected_data}) that can no longer be needed: SENT,
 * EXPIRED or CANCELLED notifications, and any other whose invitation expired (FAILED, DELIVERY_UNKNOWN, unprocessed
 * PENDING or abandoned PROCESSING). That way no encrypted token is kept indefinitely.
 * <p>
 * It does <b>not</b> delete notifications, {@code InboxEvent} (deduplication of redeliveries and replays), delivery
 * history or {@code template_data}; it does not modify the retention of Kafka or of Company Service's Outbox. Clearing
 * the column does not delete copies in backups, Kafka, Mailpit or Company DB. It is not a general retention platform.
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

    /** One round, in a short transaction. @return payloads cleaned */
    @Transactional
    public int clearRetiredSecrets() {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        int cleared = payloads.clearRetiredProtectedData(now, properties.cleanupBatchSize());
        if (cleared > 0) {
            metrics.payloadCleanup(cleared);
            log.info("Delivery: encrypted material removed from {} retired payloads", cleared);
        }
        return cleared;
    }
}
