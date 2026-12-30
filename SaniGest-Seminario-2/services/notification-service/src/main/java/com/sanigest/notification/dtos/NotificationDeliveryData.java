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
 * Immutable copy of a {@link Notification} and of its {@link NotificationPayload}'s template data, without JPA
 * entities or Hibernate proxies: it is used outside any transaction. It does <b>not</b> include {@code protected_data}
 * (only {@code NotificationSecretResolver} reads the encrypted material).
 * <p>
 * {@code templateData} is the JSON persisted from the original event (snapshot): each renderer interprets and
 * validates it with its own typed model; it is never passed as is to a template. It is {@code null} if there is no
 * payload.
 * <p>
 * {@link #toString()} without recipient or template data.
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

    /** Copies the values; the entity does not leave the caller's transaction. */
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
