package com.sanigest.notification.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import com.sanigest.notification.dtos.KafkaRecordMetadata;

/**
 * Durable quarantine of a permanently rejected Kafka record ({@code rejected_kafka_messages}).
 * <p>
 * Only metadata: location (topic/partition/offset), {@code eventId} if it could be read safely, error code,
 * semantic fingerprint (if the event could be typed) and SHA-256 of the original bytes. It does <b>not</b> store
 * the payload, tokens, emails or content: the record makes it possible to diagnose and locate the message in
 * Kafka while the topic's retention lasts, not to reprocess it on its own.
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
            throw new IllegalArgumentException("errorCode is required");
        }
        var rejectedKafkaMessage = new RejectedKafkaMessage();
        rejectedKafkaMessage.id = UUID.randomUUID();
        rejectedKafkaMessage.consumerName = metadata.consumerName();
        rejectedKafkaMessage.topic = metadata.topic();
        rejectedKafkaMessage.partitionNumber = metadata.partition();
        rejectedKafkaMessage.kafkaOffset = metadata.offset();
        rejectedKafkaMessage.eventId = eventId;
        rejectedKafkaMessage.errorCode = errorCode.length() <= ERROR_CODE_MAX ? errorCode
            : errorCode.substring(0, ERROR_CODE_MAX);
        rejectedKafkaMessage.payloadFingerprint = payloadFingerprint;
        rejectedKafkaMessage.rawPayloadSha256 = metadata.payloadSha256();
        rejectedKafkaMessage.payloadBytes = metadata.payloadBytes();
        rejectedKafkaMessage.recordTimestamp = metadata.recordTimestamp().truncatedTo(ChronoUnit.MICROS);
        rejectedKafkaMessage.receivedAt = metadata.receivedAt().truncatedTo(ChronoUnit.MICROS);
        rejectedKafkaMessage.rejectedAt = Objects.requireNonNull(now, "now").truncatedTo(ChronoUnit.MICROS);
        return rejectedKafkaMessage;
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
