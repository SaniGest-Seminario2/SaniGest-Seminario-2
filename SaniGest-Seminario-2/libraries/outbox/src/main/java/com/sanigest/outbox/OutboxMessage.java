package com.sanigest.outbox;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Evento a registrar en el outbox con sus metadatos de enrutamiento.
 *
 * @param eventId       identificador del evento; debe coincidir con {@link DomainEvent#id()} del payload
 * @param aggregateType tipo del agregado que lo origina (p. ej. {@code SALES_INVOICE})
 * @param aggregateId   id del agregado
 * @param partitionKey  clave de partición de Kafka; nunca datos personales
 * @param payload       contrato del evento, que se serializa a JSON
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

    /** Sin payload. */
    @Override
    public String toString() {
        return "OutboxMessage[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion=" + eventVersion
            + ", aggregateType=" + aggregateType + ", aggregateId=" + aggregateId + ", topic=" + topic + "]";
    }
}
