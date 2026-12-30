package com.sanigest.notification.dtos;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Incoming event that passed the contract's validation. It includes the common envelope, the source
 * service (deduced from the contract, not from the message), the semantic fingerprint and the typed
 * contract.
 */
public record ValidatedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String sourceService,
    String aggregateType,
    String aggregateId,
    String fingerprint,
    DomainEvent payload
) {
    public ValidatedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(sourceService, "sourceService");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(payload, "payload");
    }

    /** Only technical identifiers. */
    @Override
    public String toString() {
        return "ValidatedEvent[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateId=" + aggregateId + "]";
    }
}
