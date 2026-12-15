package com.sanigest.company.dtos;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.util.Objects;
import java.util.UUID;

/**
 * Evento a registrar en el outbox con sus metadatos de enrutamiento.
 *
 * @param partitionKey clave de partición de Kafka (p. ej. el id de la invitación); nunca correos ni tokens
 * @param payload      contrato del evento; su {@link DomainEvent#id()} debe ser {@code eventId}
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

    /** Sin payload. */
    @Override
    public String toString() {
        return "OutboxMessage[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateType=" + aggregateType + ", aggregateId=" + aggregateId + ", topic=" + topic + "]";
    }
}
