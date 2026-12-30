package com.sanigest.outbox;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Event to record in the outbox with its routing metadata.
 *
 * @param eventId       event identifier; must match the payload's {@link DomainEvent#id()}
 * @param aggregateType type of the aggregate that originates it (e.g. {@code SALES_INVOICE})
 * @param aggregateId   id of the aggregate
 * @param partitionKey  Kafka partition key; never personal data
 * @param payload       the event's contract, which is serialized to JSON
 */
public record OutboxMessage(
    UUID eventId,
    String eventType,
    int eventVersion,
    String aggregateType,
    String aggregateId,
    String topic,
    String partitionKey,
    DomainEvent payload
) {
    private static final Pattern TOPIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    public OutboxMessage {
        Objects.requireNonNull(eventId, "eventId");
        text(eventType, "eventType", 150);
        text(aggregateType, "aggregateType", 100);
        text(aggregateId, "aggregateId", 100);
        text(partitionKey, "partitionKey", 200);
        Objects.requireNonNull(payload, "payload");
        if (eventVersion < 1) {
            throw new IllegalArgumentException("eventVersion debe ser positivo");
        }
        if (topic == null || !TOPIC_NAME.matcher(topic).matches()) {
            throw new IllegalArgumentException("topic no es un nombre de topic válido");
        }
        if (!eventId.toString().equals(payload.id())) {
            throw new IllegalArgumentException("El id del payload no coincide con eventId");
        }
    }

    private static void text(String value, String name, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException(name + " es obligatorio y admite hasta " + max + " caracteres");
        }
    }

    /** No payload. */
    @Override
    public String toString() {
        return "OutboxMessage[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateType=" + aggregateType + ", aggregateId=" + aggregateId + ", topic=" + topic + "]";
    }
}
