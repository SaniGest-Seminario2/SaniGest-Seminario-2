package com.sanigest.notification.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.ColumnTransformer;

/**
 * Delivery data of a {@link Notification}, in its own table ({@code notification_payloads}, one to one by
 * {@code notification_id} with a local foreign key) to separate the sensitive material from the delivery
 * metadata: independent retention and deletion, and status queries do not read it.
 * <ul>
 *   <li>{@code templateData}: JSON object with the template's variables.</li>
 *   <li>{@code protectedData}: JSON object with the encrypted token exactly as it arrived (algorithm, keyId,
 *   nonce,
 *       ciphertext with its tag) and the metadata that forms the AAD. Never the clear-text token, keys or
 *       links.
 *       It can be deleted ({@link #clearProtectedData}) once it is no longer needed.</li>
 * </ul>
 * The JSON columns are written with {@code ?::jsonb}: PostgreSQL rejects invalid JSON.
 */
@Entity
@Table(name = "notification_payloads")
public class NotificationPayload {

    /** Version of the format of {@code templateData}/{@code protectedData}. */
    public static final int CURRENT_VERSION = 1;

    @Id
    @Column(name = "notification_id")
    private UUID notificationId;

    @Column(name = "payload_version", nullable = false, updatable = false)
    private Integer payloadVersion;

    @Column(name = "template_data", nullable = false, updatable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String templateData;

    @Column(name = "protected_data", columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String protectedData;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    protected NotificationPayload() {}

    public static NotificationPayload create(UUID notificationId, String templateData, String protectedData, Instant now) {
        var payload = new NotificationPayload();
        payload.notificationId = Objects.requireNonNull(notificationId, "notificationId");
        payload.payloadVersion = CURRENT_VERSION;
        payload.templateData = requireJson(templateData, "templateData");
        payload.protectedData = protectedData == null ? null : requireJson(protectedData, "protectedData");
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        payload.createdAt = at;
        payload.updatedAt = at;
        return payload;
    }

    /** Deletes the encrypted material (delivery finished, invitation expired or cancelled). Idempotent. */
    public void clearProtectedData(Instant now) {
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        if (at.isBefore(createdAt)) {
            throw new IllegalArgumentException("now is before createdAt");
        }
        if (protectedData != null) {
            protectedData = null;
            updatedAt = at;
        }
    }

    public boolean hasProtectedData() {
        return protectedData != null;
    }

    private static String requireJson(String value, String field) {
        if (value == null || value.isBlank() || !value.strip().startsWith("{")) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        return value;
    }

    public UUID getNotificationId() { return notificationId; }
    public Integer getPayloadVersion() { return payloadVersion; }
    public String getTemplateData() { return templateData; }
    public String getProtectedData() { return protectedData; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    /** Without template data or protected material. */
    @Override
    public String toString() {
        return "NotificationPayload[notificationId=" + notificationId + ", payloadVersion=" + payloadVersion
            + ", protectedData=" + (protectedData == null ? "<none>" : "<redacted>") + "]";
    }
}
