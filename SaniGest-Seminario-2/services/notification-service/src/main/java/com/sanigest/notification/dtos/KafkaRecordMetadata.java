package com.sanigest.notification.dtos;

import java.time.Instant;
import java.util.Objects;

/**
 * Transport metadata of a consumed record. It is for auditing and diagnosis; never for identifying the event
 * (the same {@code eventId} may arrive at other offsets).
 *
 * @param consumerName    stable logical consumer (not the host or the worker)
 * @param recordTimestamp the record's timestamp in Kafka
 * @param receivedAt      local instant of reception
 * @param payloadSha256   hexadecimal SHA-256 of the value's UTF-8 bytes, or {@code null} if there is no value
 * @param payloadBytes    size of the value in UTF-8 bytes (0 if there is no value)
 */
public record KafkaRecordMetadata(
    String consumerName,
    String topic,
    int partition,
    long offset,
    Instant recordTimestamp,
    Instant receivedAt,
    String payloadSha256,
    int payloadBytes
) {
    public KafkaRecordMetadata {
        Objects.requireNonNull(consumerName, "consumerName");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(recordTimestamp, "recordTimestamp");
        Objects.requireNonNull(receivedAt, "receivedAt");
        if (partition < 0 || offset < 0 || payloadBytes < 0) {
            throw new IllegalArgumentException("Metadata de transporte inválida");
        }
    }

    /** Coordinates for logs: without the message's content. */
    public String coordinates() {
        return topic + "-" + partition + "@" + offset;
    }
}
