package com.sanigest.notification.entity;

import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.dtos.KafkaRecordMetadata;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import com.sanigest.notification.enums.InboxStatus;

/**
 * Registro Inbox de un evento consumido ({@code inbox_events}). Solo metadatos para deduplicación, auditoría y
 * diagnóstico: <b>no</b> guarda el payload (correo, datos de empresa, token cifrado).
 * <ul>
 *   <li>Identidad: {@code (consumer_name, event_id)} es único. {@code topic/partition/offset} son solo la
 *       primera ubicación observada.</li>
 *   <li>{@code payloadFingerprint}: SHA-256 de la forma canónica del evento (ver
 *       {@link com.sanigest.notification.security.EventFingerprint}); detecta un {@code eventId} reutilizado con
 *       otro contenido.</li>
 *   <li>Las filas se insertan con {@code INSERT … ON CONFLICT DO NOTHING} y las transiciones se hacen con SQL
 *       condicional ({@link InboxEventRepositoryCustom}); la entidad no expone setters.</li>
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

    /** Fila RECEIVED para un evento válido; pasará a PROCESSED en la misma transacción. */
    public static InboxEvent received(ValidatedEvent event, KafkaRecordMetadata metadata, Instant now) {
        return build(event.eventId(), event.eventType(), event.eventVersion(), event.sourceService(),
            event.aggregateType(), event.aggregateId(), event.fingerprint(), event.occurredAt(), metadata, now,
            InboxStatus.RECEIVED, null);
    }

    /** Fila REJECTED para un evento identificable que no cumple el contrato. */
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
        var e = new InboxEvent();
        e.id = UUID.randomUUID();
        e.consumerName = Objects.requireNonNull(metadata, "metadata").consumerName();
        e.eventId = Objects.requireNonNull(eventId, "eventId");
        e.eventType = truncate(Objects.requireNonNull(eventType, "eventType"), EVENT_TYPE_MAX);
        e.eventVersion = eventVersion;
        e.sourceService = Objects.requireNonNull(sourceService, "sourceService");
        e.aggregateType = truncate(Objects.requireNonNull(aggregateType, "aggregateType"), AGGREGATE_TYPE_MAX);
        e.aggregateId = truncate(Objects.requireNonNull(aggregateId, "aggregateId"), AGGREGATE_ID_MAX);
        e.topic = metadata.topic();
        e.partitionNumber = metadata.partition();
        e.kafkaOffset = metadata.offset();
        e.payloadFingerprint = Objects.requireNonNull(fingerprint, "fingerprint");
        e.status = status;
        e.occurredAt = Objects.requireNonNull(occurredAt, "occurredAt").truncatedTo(ChronoUnit.MICROS);
        e.receivedAt = metadata.receivedAt().truncatedTo(ChronoUnit.MICROS);
        e.lastErrorCode = errorCode == null ? null : truncate(errorCode, ERROR_CODE_MAX);
        e.createdAt = at;
        e.updatedAt = at;
        e.version = 0L;
        return e;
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
