package com.sanigest.notification.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.UUID;

/**
 * Eliminación controlada del material cifrado ({@code protected_data}) de {@code notification_payloads}. Solo anula esa
 * columna: la fila, {@code template_data}, la notificación y el {@code InboxEvent} (deduplicación) se conservan.
 * Deben ejecutarse dentro de una transacción.
 */
public interface NotificationPayloadRepositoryCustom {

    /** @return {@code true} si había material y se eliminó; idempotente */
    boolean clearProtectedData(UUID notificationId, Instant now);

    /** @return payloads cuyo material se eliminó */
    int clearProtectedDataOf(Collection<UUID> notificationIds, Instant now);

    /**
     * Elimina, en un lote acotado ({@code FOR UPDATE SKIP LOCKED}), el material de las notificaciones que ya no pueden
     * necesitarlo: SENT, EXPIRED y CANCELLED; y cualquier otra (FAILED, DELIVERY_UNKNOWN, PENDING o PROCESSING
     * abandonada) cuya invitación ya venció. FAILED y DELIVERY_UNKNOWN de tipos sin expiración no conservan material.
     *
     * @return payloads limpiados
     */
    int clearRetiredProtectedData(Instant now, int limit);
}
