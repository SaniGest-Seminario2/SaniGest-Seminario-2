package com.sanigest.company.dtos;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.util.Objects;
import java.util.UUID;

/**
 * Event to record in the outbox with its routing metadata.
 *
 * @param partitionKey Kafka partition key (e.g. the invitation's id); never emails or tokens
 * @param payload      the event's contract; its {@link DomainEvent#id()} must be {@code eventId}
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
    public OutboxMessage {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(payload, "payload");
    }

    /** No payload. */
    @Override
    public String toString() {
        return "OutboxMessage[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateType=" + aggregateType + ", aggregateId=" + aggregateId + ", topic=" + topic + "]";
    }
}
