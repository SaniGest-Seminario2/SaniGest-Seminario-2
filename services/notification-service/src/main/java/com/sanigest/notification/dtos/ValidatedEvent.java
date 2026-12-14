package com.sanigest.notification.dtos;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Evento entrante que superó la validación del contrato. Incluye el sobre común, el servicio de origen
 * (deducido del contrato, no del mensaje), el fingerprint semántico y el contrato tipado.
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

    /** Solo identificadores técnicos. */
    @Override
    public String toString() {
        return "ValidatedEvent[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateId=" + aggregateId + "]";
    }
}
