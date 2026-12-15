package com.sanigest.notification.dtos;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Notificación reclamada por el Delivery Worker: copia inmutable de la fila tras confirmar la reclamación, sin
 * entidades JPA ni proxies de Hibernate, para usarla fuera de cualquier transacción mientras se descifra, renderiza y
 * envía. No contiene destinatario, token, enlace ni contenido renderizado.
 *
 * @param notificationId            identificador estable de la entrega
 * @param claimId                   identificador de esta reclamación; fencing token de todas las actualizaciones
 * @param attempts                  reclamaciones contadas, incluida la actual
 * @param lockedUntil               fin del lease
 * @param expiresAt                 vigencia original de la invitación ({@code null} si el tipo no expira)
 * @param reclaimedAfterLeaseExpiry {@code true} si estaba PROCESSING con lease vencido (sin envío iniciado)
 */
public record ClaimedNotification(
    UUID notificationId,
    UUID claimId,
    NotificationType type,
    NotificationChannel channel,
    int attempts,
    Instant lockedUntil,
    Instant expiresAt,
    boolean reclaimedAfterLeaseExpiry
) {

    public ClaimedNotification {
        Objects.requireNonNull(notificationId, "notificationId");
        Objects.requireNonNull(claimId, "claimId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(lockedUntil, "lockedUntil");
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts debe ser al menos 1 en una notificación reclamada");
        }
    }

    /** Vence exactamente en {@code expiresAt}: {@code now >= expiresAt}. */
    public boolean isExpired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /** Solo identificadores técnicos y estado (el registro no tiene datos sensibles, pero se fija el formato). */
    @Override
    public String toString() {
        return "ClaimedNotification[notificationId=" + notificationId + ", claimId=" + claimId + ", type=" + type
            + ", channel=" + channel + ", attempts=" + attempts + ", lockedUntil=" + lockedUntil + "]";
    }
}
