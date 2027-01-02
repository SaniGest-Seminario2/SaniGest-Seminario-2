package com.sanigest.notification.dtos;

import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Notification claimed by the Delivery Worker: an immutable copy of the row after committing the claim, without JPA
 * entities or Hibernate proxies, to use it outside any transaction while it is decrypted, rendered and sent. It does
 * not contain recipient, token, link or rendered content.
 *
 * @param notificationId            the delivery's stable identifier
 * @param claimId                   identifier of this claim; fencing token of all the updates
 * @param attempts                  claims counted, including the current one
 * @param lockedUntil               end of the lease
 * @param expiresAt                 the invitation's original validity ({@code null} if the type does not expire)
 * @param reclaimedAfterLeaseExpiry {@code true} if it was PROCESSING with an expired lease (sending not started)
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
            throw new IllegalArgumentException("attempts must be at least 1 on a claimed notification");
        }
    }

    /** It expires exactly at {@code expiresAt}: {@code now >= expiresAt}. */
    public boolean isExpired(Instant now) {
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    /** Only technical identifiers and status (the record has no sensitive data, but the format is fixed). */
    @Override
    public String toString() {
        return "ClaimedNotification[notificationId=" + notificationId + ", claimId=" + claimId + ", type=" + type
            + ", channel=" + channel + ", attempts=" + attempts + ", lockedUntil=" + lockedUntil + "]";
    }
}
