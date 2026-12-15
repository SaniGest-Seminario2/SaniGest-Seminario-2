package com.sanigest.notification.dtos;

import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Copia inmutable de una {@link Notification} y de los datos de plantilla de su {@link NotificationPayload}, sin
 * entidades JPA ni proxies de Hibernate: se usa fuera de cualquier transacción. <b>No</b> incluye
 * {@code protected_data} (el material cifrado lo lee solo {@code NotificationSecretResolver}).
 * <p>
 * {@code templateData} es el JSON persistido desde el evento original (snapshot): cada renderer lo interpreta y valida
 * con su propio modelo tipado; nunca se pasa tal cual a una plantilla. Es {@code null} si no hay payload.
 * <p>
 * {@link #toString()} sin destinatario ni datos de plantilla.
 */
public record NotificationDeliveryData(
    UUID notificationId,
    UUID sourceEventId,
    String sourceService,
    Long companyId,
    String referenceId,
    NotificationType type,
    NotificationChannel channel,
    String recipient,
    String templateKey,
    Integer templateVersion,
    NotificationStatus status,
    UUID claimId,
    Instant expiresAt,
    String templateData
) {

    public NotificationDeliveryData {
        Objects.requireNonNull(notificationId, "notificationId");
    }

    /** Copia los valores; la entidad no sale de la transacción del llamador. */
    public static NotificationDeliveryData of(Notification n, NotificationPayload payload) {
        Objects.requireNonNull(n, "notification");
        String templateData = payload != null && n.getId().equals(payload.getNotificationId())
            ? payload.getTemplateData() : null;
        return new NotificationDeliveryData(n.getId(), n.getSourceEventId(), n.getSourceService(), n.getCompanyId(),
            n.getReferenceId(), n.getType(), n.getChannel(), n.getRecipient(), n.getTemplateKey(), n.getTemplateVersion(),
            n.getStatus(), n.getClaimId(), n.getExpiresAt(), templateData);
    }

    @Override
    public String toString() {
        return "NotificationDeliveryData[notificationId=" + notificationId + ", sourceEventId=" + sourceEventId
            + ", type=" + type + ", channel=" + channel + ", templateKey=" + templateKey + ", templateVersion="
            + templateVersion + ", status=" + status + "]";
    }
}
