package com.sanigest.notification.entity;

import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.status.InboxStatus;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Inbox record of a consumed event ({@code inbox_events}). Only metadata for deduplication, auditing and
 * diagnosis: it does <b>not</b> store the payload (email, company data, encrypted token).
 * <ul>
 *   <li>Identity: {@code (consumer_name, event_id)} is unique. {@code topic/partition/offset} are only the
 *       first observed location.</li>
 *   <li>{@code payloadFingerprint}: SHA-256 of the event's canonical form (see
 *       {@link com.sanigest.notification.security.EventFingerprint}); it detects an {@code eventId} reused with
 *       other content.</li>
 *   <li>Rows are inserted with {@code INSERT … ON CONFLICT DO NOTHING} and transitions are made with conditional
 *       SQL ({@link InboxEventRepositoryCustom}); the entity exposes no setters.</li>
 * </ul>
 */
@Entity
@Table(name = "inbox_events")
public class InboxEvent {

    public static final int CONSUMER_NAME_MAX = 100;
    public static final int EVENT_TYPE_MAX = 150;
    public static final int SOURCE_SERVICE_MAX = 100;
    public static final int AGGREGATE_TYPE_MAX = 100;
    public static final int AGGREGATE_ID_MAX = 100;
    public static final int TOPIC_MAX = 249;
    public static final int ERROR_CODE_MAX = 100;

    @Id
    private UUID id;

    @Column(name = "consumer_name", nullable = false, updatable = false, length = CONSUMER_NAME_MAX)
    private String consumerName;

    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, updatable = false, length = EVENT_TYPE_MAX)
    private String eventType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    @Column(name = "source_service", nullable = false, updatable = false, length = SOURCE_SERVICE_MAX)
    private String sourceService;

    @Column(name = "aggregate_type", nullable = false, updatable = false, length = AGGREGATE_TYPE_MAX)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, updatable = false, length = AGGREGATE_ID_MAX)
    private String aggregateId;

    @Column(nullable = false, updatable = false, length = TOPIC_MAX)
    private String topic;

    @Column(name = "partition_number", nullable = false, updatable = false)
    private Integer partitionNumber;

    @Column(name = "kafka_offset", nullable = false, updatable = false)
    private Long kafkaOffset;

    @Column(name = "payload_fingerprint", nullable = false, updatable = false, length = 64)
    private String payloadFingerprint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private InboxStatus status;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "last_error_code", length = ERROR_CODE_MAX)
    private String lastErrorCode;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    protected InboxEvent() {}

    /** RECEIVED row for a valid event; it will move to PROCESSED in the same transaction. */
    public static InboxEvent received(ValidatedEvent event, KafkaRecordMetadata metadata, Instant now) {
        return build(event.eventId(), event.eventType(), event.eventVersion(), event.sourceService(),
            event.aggregateType(), event.aggregateId(), event.fingerprint(), event.occurredAt(), metadata, now,
            InboxStatus.RECEIVED, null);
    }

    /** REJECTED row for an identifiable event that does not meet the contract. */
    public static InboxEvent rejected(UUID eventId, String eventType, int eventVersion, String sourceService,
                                      String aggregateType, String aggregateId, String fingerprint,
                                      Instant occurredAt, KafkaRecordMetadata metadata, Instant now, String errorCode) {
        return build(eventId, eventType, eventVersion, sourceService, aggregateType, aggregateId, fingerprint,
            occurredAt, metadata, now, InboxStatus.REJECTED, Objects.requireNonNull(errorCode, "errorCode"));
    }

    private static InboxEvent build(UUID eventId, String eventType, int eventVersion, String sourceService,
                                    String aggregateType, String aggregateId, String fingerprint, Instant occurredAt,
                                    KafkaRecordMetadata metadata, Instant now, InboxStatus status, String errorCode) {
        Instant at = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        var inboxEvent = new InboxEvent();
        inboxEvent.id = UUID.randomUUID();
        inboxEvent.consumerName = Objects.requireNonNull(metadata, "metadata").consumerName();
        inboxEvent.eventId = Objects.requireNonNull(eventId, "eventId");
        inboxEvent.eventType = truncate(Objects.requireNonNull(eventType, "eventType"), EVENT_TYPE_MAX);
        inboxEvent.eventVersion = eventVersion;
        inboxEvent.sourceService = Objects.requireNonNull(sourceService, "sourceService");
        inboxEvent.aggregateType = truncate(Objects.requireNonNull(aggregateType, "aggregateType"), AGGREGATE_TYPE_MAX);
        inboxEvent.aggregateId = truncate(Objects.requireNonNull(aggregateId, "aggregateId"), AGGREGATE_ID_MAX);
        inboxEvent.topic = metadata.topic();
        inboxEvent.partitionNumber = metadata.partition();
        inboxEvent.kafkaOffset = metadata.offset();
        inboxEvent.payloadFingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
        inboxEvent.status = status;
        inboxEvent.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt").truncatedTo(ChronoUnit.MICROS);
        inboxEvent.receivedAt = metadata.receivedAt().truncatedTo(ChronoUnit.MICROS);
        inboxEvent.lastErrorCode = errorCode == null ? null : truncate(errorCode, ERROR_CODE_MAX);
        inboxEvent.createdAt = at;
        inboxEvent.updatedAt = at;
        inboxEvent.version = 0L;
        return inboxEvent;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    public UUID getId() { return id; }
    public String getConsumerName() { return consumerName; }
    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public Integer getEventVersion() { return eventVersion; }
    public String getSourceService() { return sourceService; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getTopic() { return topic; }
    public Integer getPartitionNumber() { return partitionNumber; }
    public Long getKafkaOffset() { return kafkaOffset; }
    public String getPayloadFingerprint() { return payloadFingerprint; }
    public InboxStatus getStatus() { return status; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getProcessedAt() { return processedAt; }
    public String getLastErrorCode() { return lastErrorCode; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }

    @Override
    public String toString() {
        return "InboxEvent[id=" + id + ", consumerName=" + consumerName + ", eventId=" + eventId + ", eventType="
            + eventType + ", status=" + status + "]";
    }
}
