package com.sanigest.messaging.kafka.contract;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Kafka record received without deserializing, with its transport metadata. The consumer decides how to
 * interpret {@code value}: the library does not instantiate classes from the message's content.
 *
 * @param value     the record's value as UTF-8 text; {@code null} if it is a tombstone
 * @param timestamp the record's timestamp according to Kafka
 * @param headers   headers as UTF-8 text (last value of each name; null headers are omitted)
 */
public record IncomingRecord(
    String topic,
    int partition,
    long offset,
    String key,
    String value,
    Instant timestamp,
    Map<String, String> headers
) {
    public IncomingRecord {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(timestamp, "timestamp");
        headers = Map.copyOf(Objects.requireNonNull(headers, "headers"));
    }

    /** Header value or {@code null}. */
    public String header(String name) {
        return headers.get(name);
    }

    /** No key, value or headers: they may contain personal data or encrypted material. */
    @Override
    public String toString() {
        return "IncomingRecord[topic=" + topic + ", partition=" + partition + ", offset=" + offset + "]";
    }
}
