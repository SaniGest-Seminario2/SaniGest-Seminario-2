package com.sanigest.user.entity;

import com.sanigest.user.enums.IdentityAuditAction;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

/**
 * Auditoría de cambios de identidad, solo inserción (triggers en {@code db/identity-audit-events.sql}). Guarda qué
 * campos cambiaron, nunca sus valores (ni correos ni nombres).
 */
@Entity
@Immutable
@Table(name = "identity_audit_events", indexes = {
    @Index(name = "idx_identity_audit_events_user", columnList = "user_id, occurred_at")
})
public class IdentityAuditEvent {

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private IdentityAuditAction action;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /** Nombres de campo separados por comas (p. ej. {@code email,emailVerified}). */
    @Column(name = "changed_fields", updatable = false, length = 200)
    private String changedFields;

    /** {@code iat} del token que originó el cambio. */
    @Column(name = "token_issued_at", updatable = false)
    private Instant tokenIssuedAt;

    @Column(name = "correlation_id", updatable = false, length = 64)
    private String correlationId;

    protected IdentityAuditEvent() {}

    public IdentityAuditEvent(Instant occurredAt, IdentityAuditAction action, UUID userId, String changedFields,
            Instant tokenIssuedAt, String correlationId) {
        this.id = UUID.randomUUID();
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt");
        this.action = Objects.requireNonNull(action, "action");
        this.userId = Objects.requireNonNull(userId, "userId");
        this.changedFields = changedFields;
        this.tokenIssuedAt = tokenIssuedAt;
        this.correlationId = correlationId;
    }

    public UUID getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public IdentityAuditAction getAction() { return action; }
    public UUID getUserId() { return userId; }
    public String getChangedFields() { return changedFields; }
    public Instant getTokenIssuedAt() { return tokenIssuedAt; }
    public String getCorrelationId() { return correlationId; }
}
