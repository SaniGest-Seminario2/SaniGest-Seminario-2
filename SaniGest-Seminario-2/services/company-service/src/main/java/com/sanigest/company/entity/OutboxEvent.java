package com.sanigest.company.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.ColumnTransformer;
import com.sanigest.company.enums.OutboxStatus;

/**
 * Domain event pending publication, stored in the same transaction as the business change (Transactional
 * Outbox).
 * <ul>
 *   <li>{@code id} is the event's stable identifier: it is the same on every publication attempt
 *       and in the payload. It is not the aggregate's id.</li>
 *   <li>{@code aggregateType}/{@code aggregateId} identify the aggregate without a JPA relationship, to
 *   allow
 *       events from other aggregates.</li>
 *   <li>{@code payload} is a JSON object in a {@code jsonb} column.</li>
 *   <li>{@code attempts}, {@code nextAttemptAt}, {@code lockedBy}/{@code lockedUntil}/{@code claimId} and
 *       {@code version} are managed by the publisher ({@link OutboxClaimService},
 *       {@link OutboxStateService})
 *       through conditional SQL; the entity exposes no transitions so as not to compete with it.</li>
 *   <li>{@code claimId} changes on each claim and acts as a fencing token: only the holder of the
 *       current claim can close it.</li>
 * </ul>
 * Additional constraints and partial indexes: {@code db/outbox-events.sql}.
 */
@Entity
@Table(
    name = "outbox_events",
    indexes = @Index(name = "idx_outbox_aggregate", columnList = "aggregate_type, aggregate_id")
)
public class OutboxEvent {

    public static final int AGGREGATE_TYPE_MAX = 100;
    public static final int AGGREGATE_ID_MAX = 100;
    public static final int EVENT_TYPE_MAX = 150;
    public static final int TOPIC_MAX = 249;
    public static final int PARTITION_KEY_MAX = 200;
    public static final int LAST_ERROR_MAX = 1000;
    public static final int LOCKED_BY_MAX = 100;

    @Id
    private UUID id;

    @Column(name = "aggregate_type", nullable = false, updatable = false, length = AGGREGATE_TYPE_MAX)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false, length = AGGREGATE_ID_MAX)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, updatable = false, length = EVENT_TYPE_MAX)
    private String eventType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    @Column(nullable = false, updatable = false, length = TOPIC_MAX)
    private String topic;

    @Column(name = "partition_key", nullable = false, updatable = false, length = PARTITION_KEY_MAX)
    private String partitionKey;

    // The JSON text is converted to jsonb in PostgreSQL; it does not go through any Hibernate
    // serializer, so it cannot end up encoded twice as a string.
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    @ColumnTransformer(write = "?::jsonb")
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OutboxStatus status;

    @Column(nullable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "last_error", length = LAST_ERROR_MAX)
    private String lastError;

    @Column(name = "locked_by", length = LOCKED_BY_MAX)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "claim_id")
    private UUID claimId;

    @Version
    @Column(nullable = false)
    private Long version;

    protected OutboxEvent() {}

    /** PENDING event, publishable from {@code now}, without attempts or lease. */
    public OutboxEvent(
        UUID id,
        String aggregateType,
        String aggregateId,
        String eventType,
        int eventVersion,
        String topic,
        String partitionKey,
        String payload,
        Instant now
    ) {
        this.id = Objects.requireNonNull(id, "id");
        this.aggregateType = text(aggregateType, "aggregateType", AGGREGATE_TYPE_MAX);
        this.aggregateId = text(aggregateId, "aggregateId", AGGREGATE_ID_MAX);
        this.eventType = text(eventType, "eventType", EVENT_TYPE_MAX);
        if (eventVersion <= 0) {
            throw new IllegalArgumentException("eventVersion debe ser mayor que cero");
        }
        this.eventVersion = eventVersion;
        this.topic = text(topic, "topic", TOPIC_MAX);
        this.partitionKey = text(partitionKey, "partitionKey", PARTITION_KEY_MAX);
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("payload es obligatorio");
        }
        this.payload = payload;
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        this.status = OutboxStatus.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = at;
        this.createdAt = at;
        this.updatedAt = at;
    }

    private static String text(String value, String field, int max) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " es obligatorio");
        }
        if (value.length() > max) {
            throw new IllegalArgumentException(field + " excede " + max + " caracteres");
        }
        return value;
    }

    public UUID getId() { return id; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public Integer getEventVersion() { return eventVersion; }
    public String getTopic() { return topic; }
    public String getPartitionKey() { return partitionKey; }
    public String getPayload() { return payload; }
    public OutboxStatus getStatus() { return status; }
    public Integer getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public String getLastError() { return lastError; }
    public String getLockedBy() { return lockedBy; }
    public Instant getLockedUntil() { return lockedUntil; }
    public UUID getClaimId() { return claimId; }
    public Long getVersion() { return version; }

    /** Without payload: it may contain personal data and encrypted material. */
    @Override
    public String toString() {
        return "OutboxEvent[id=" + id + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateType=" + aggregateType + ", aggregateId=" + aggregateId + ", status=" + status
            + ", attempts=" + attempts + "]";
    }
}
