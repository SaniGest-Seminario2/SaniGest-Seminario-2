package com.sanigest.notification.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import com.sanigest.notification.dtos.KafkaRecordMetadata;

/**
 * Cuarentena durable de un registro Kafka rechazado de forma permanente ({@code rejected_kafka_messages}).
 * <p>
 * Solo metadatos: ubicación (topic/partición/offset), {@code eventId} si se pudo leer con seguridad, código de
 * error, fingerprint semántico (si el evento era tipable) y SHA-256 de los bytes originales. <b>No</b> guarda el
 * payload, tokens, correos ni contenido: el registro permite diagnosticar y localizar el mensaje en Kafka
 * mientras dure la retención del topic, no reprocesarlo por sí solo.
 */
@Entity
@Table(name = "rejected_kafka_messages")
public class RejectedKafkaMessage {

    public static final int ERROR_CODE_MAX = 100;

    @Id
    private UUID id;

    @Column(name = "consumer_name", nullable = false, updatable = false, length = 100)
    private String consumerName;

    @Column(nullable = false, updatable = false, length = 249)
    private String topic;

    @Column(name = "partition_number", nullable = false, updatable = false)
    private Integer partitionNumber;

    @Column(name = "kafka_offset", nullable = false, updatable = false)
    private Long kafkaOffset;

    @Column(name = "event_id", updatable = false)
    private UUID eventId;

    @Column(name = "error_code", nullable = false, updatable = false, length = ERROR_CODE_MAX)
    private String errorCode;

    @Column(name = "payload_fingerprint", updatable = false, length = 64)
    private String payloadFingerprint;

    @Column(name = "raw_payload_sha256", updatable = false, length = 64)
    private String rawPayloadSha256;

    @Column(name = "payload_bytes", nullable = false, updatable = false)
    private Integer payloadBytes;

    @Column(name = "record_timestamp", nullable = false, updatable = false)
    private Instant recordTimestamp;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "rejected_at", nullable = false, updatable = false)
    private Instant rejectedAt;

    protected RejectedKafkaMessage() {}

    public static RejectedKafkaMessage of(KafkaRecordMetadata metadata, String errorCode, UUID eventId,
                                          String payloadFingerprint, Instant now) {
        Objects.requireNonNull(metadata, "metadata");
        if (errorCode == null || errorCode.isBlank()) {
            throw new IllegalArgumentException("errorCode es obligatorio");
        }
        var m = new RejectedKafkaMessage();
        m.id = UUID.randomUUID();
        m.consumerName = metadata.consumerName();
        m.topic = metadata.topic();
        m.partitionNumber = metadata.partition();
        m.kafkaOffset = metadata.offset();
        m.eventId = eventId;
        m.errorCode = errorCode.length() <= ERROR_CODE_MAX ? errorCode : errorCode.substring(0, ERROR_CODE_MAX);
        m.payloadFingerprint = payloadFingerprint;
        m.rawPayloadSha256 = metadata.payloadSha256();
        m.payloadBytes = metadata.payloadBytes();
        m.recordTimestamp = metadata.recordTimestamp().truncatedTo(ChronoUnit.MICROS);
        m.receivedAt = metadata.receivedAt().truncatedTo(ChronoUnit.MICROS);
        m.rejectedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        return m;
    }

    public UUID getId() { return id; }
    public String getConsumerName() { return consumerName; }
    public String getTopic() { return topic; }
    public Integer getPartitionNumber() { return partitionNumber; }
    public Long getKafkaOffset() { return kafkaOffset; }
    public UUID getEventId() { return eventId; }
    public String getErrorCode() { return errorCode; }
    public String getPayloadFingerprint() { return payloadFingerprint; }
    public String getRawPayloadSha256() { return rawPayloadSha256; }
    public Integer getPayloadBytes() { return payloadBytes; }
    public Instant getRecordTimestamp() { return recordTimestamp; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getRejectedAt() { return rejectedAt; }

    @Override
    public String toString() {
        return "RejectedKafkaMessage[" + topic + "-" + partitionNumber + "@" + kafkaOffset + ", errorCode=" + errorCode
            + ", eventId=" + eventId + "]";
    }
}
