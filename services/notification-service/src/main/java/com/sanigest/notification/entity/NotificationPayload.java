package com.sanigest.notification.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.ColumnTransformer;

/**
 * Datos de entrega de una {@link Notification}, en una tabla propia ({@code notification_payloads}, uno a uno
 * por {@code notification_id} con clave foránea local) para separar el material sensible de los metadatos de
 * entrega: retención y borrado independientes, y las consultas de estado no lo leen.
 * <ul>
 *   <li>{@code templateData}: objeto JSON con las variables de la plantilla.</li>
 *   <li>{@code protectedData}: objeto JSON con el token cifrado tal como llegó (algoritmo, keyId, nonce,
 *       ciphertext con su tag) y los metadatos que forman el AAD. Nunca el token en claro, claves ni enlaces.
 *       Puede eliminarse ({@link #clearProtectedData}) cuando deje de ser necesario.</li>
 * </ul>
 * Las columnas JSON se escriben con {@code ?::jsonb}: PostgreSQL rechaza JSON inválido.
 */
@Entity
@Table(name = "notification_payloads")
public class NotificationPayload {

    /** Versión del formato de {@code templateData}/{@code protectedData}. */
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
        var p = new NotificationPayload();
        p.notificationId = Objects.requireNonNull(notificationId, "notificationId");
        p.payloadVersion = CURRENT_VERSION;
        p.templateData = requireJson(templateData, "templateData");
        p.protectedData = protectedData == null ? null : requireJson(protectedData, "protectedData");
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        p.createdAt = at;
        p.updatedAt = at;
        return p;
    }

    /** Elimina el material cifrado (entrega terminada, invitación vencida o cancelada). Idempotente. */
    public void clearProtectedData(Instant now) {
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        if (at.isBefore(createdAt)) {
            throw new IllegalArgumentException("now es anterior a createdAt");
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
            throw new IllegalArgumentException(field + " debe ser un objeto JSON");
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

    /** Sin datos de plantilla ni material protegido. */
    @Override
    public String toString() {
        return "NotificationPayload[notificationId=" + notificationId + ", payloadVersion=" + payloadVersion
            + ", protectedData=" + (protectedData == null ? "<none>" : "<redacted>") + "]";
    }
}
