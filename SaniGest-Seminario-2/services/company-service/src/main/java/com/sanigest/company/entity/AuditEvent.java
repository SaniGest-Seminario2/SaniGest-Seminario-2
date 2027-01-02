package com.sanigest.company.entity;

import com.sanigest.company.enums.action.AuditAction;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Business audit record, <b>append-only</b>: the application only inserts and a PostgreSQL trigger
 * ({@code trg_audit_events_immutable}) rejects any UPDATE or DELETE.
 * <p>
 * It is written in the same transaction as the audited change: if the change is rolled back, so is the record,
 * and no committed change exists without its record. Only IDs, codes and the correlation; never tokens, hashes,
 * emails, names or request bodies. {@code details} accepts {@code key=value} pairs of low sensitivity (e.g.
 * {@code fromRole=CASHIER,toRole=BILLER}).
 */
@Entity
@Table(name = "audit_events", indexes = {
    @Index(name = "idx_audit_events_company_occurred", columnList = "company_id, occurred_at"),
    @Index(name = "idx_audit_events_target_user", columnList = "target_user_id, occurred_at")
})
public class AuditEvent {

    public static final int MAX_DETAILS = 500;

    @Id
    private UUID id;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private AuditAction action;

    @Column(nullable = false, updatable = false, length = 20)
    private String outcome;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    /** Service that originated the operation (today always company-service itself serving a user). */
    @Column(name = "actor_service", nullable = false, updatable = false, length = 60)
    private String actorService;

    @Column(name = "company_id", updatable = false)
    private Long companyId;

    @Column(name = "target_user_id", updatable = false)
    private UUID targetUserId;

    @Column(name = "target_type", updatable = false, length = 40)
    private String targetType;

    @Column(name = "target_id", updatable = false, length = 64)
    private String targetId;

    @Column(name = "correlation_id", updatable = false, length = 64)
    private String correlationId;

    @Column(updatable = false, length = MAX_DETAILS)
    private String details;

    protected AuditEvent() {}

    public AuditEvent(UUID id, Instant occurredAt, AuditAction action, String outcome, UUID actorUserId,
            String actorService, Long companyId, UUID targetUserId, String targetType, String targetId,
            String correlationId, String details) {
        this.id = Objects.requireNonNull(id, "id");
        this.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt").truncatedTo(ChronoUnit.MICROS);
        this.action = Objects.requireNonNull(action, "action");
        this.outcome = Objects.requireNonNull(outcome, "outcome");
        this.actorUserId = actorUserId;
        this.actorService = Objects.requireNonNull(actorService, "actorService");
        this.companyId = companyId;
        this.targetUserId = targetUserId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.correlationId = correlationId;
        if (details != null && details.length() > MAX_DETAILS) {
            throw new IllegalArgumentException("details supera " + MAX_DETAILS + " caracteres");
        }
        this.details = details;
    }

    public UUID getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public AuditAction getAction() { return action; }
    public String getOutcome() { return outcome; }
    public UUID getActorUserId() { return actorUserId; }
    public String getActorService() { return actorService; }
    public Long getCompanyId() { return companyId; }
    public UUID getTargetUserId() { return targetUserId; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public String getCorrelationId() { return correlationId; }
    public String getDetails() { return details; }

    @Override
    public String toString() {
        return "AuditEvent[id=" + id + ", action=" + action + ", companyId=" + companyId + "]";
    }
}
