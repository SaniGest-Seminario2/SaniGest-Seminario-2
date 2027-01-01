package com.sanigest.notification.repository.custom;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Controlled deletion of the encrypted material ({@code protected_data}) of {@code notification_payloads}. It only
 * nulls that
 * column: the row, {@code template_data}, the notification and the {@code InboxEvent} (deduplication) are kept.
 * They must run within a transaction.
 */
public interface NotificationPayloadRepositoryCustom {

    /** @return {@code true} if there was material and it was deleted; idempotent */
    boolean clearProtectedData(UUID notificationId, Instant now);

    /** @return payloads whose material was deleted */
    int clearProtectedDataOf(Collection<UUID> notificationIds, Instant now);

    /**
     * Deletes, in a bounded batch ({@code FOR UPDATE SKIP LOCKED}), the material of the notifications that can no
     * longer
     * need it: SENT, EXPIRED and CANCELLED; and any other (FAILED, DELIVERY_UNKNOWN, PENDING or abandoned PROCESSING)
     * whose invitation already expired. FAILED and DELIVERY_UNKNOWN of types without an expiration keep no material.
     *
     * @return payloads cleaned
     */
    int clearRetiredProtectedData(Instant now, int limit);
}
