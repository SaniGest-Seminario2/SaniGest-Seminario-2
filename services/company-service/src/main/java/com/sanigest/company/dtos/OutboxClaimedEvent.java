package com.sanigest.company.dtos;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Evento reclamado para publicación: copia inmutable de la fila, sin entidades JPA ni proxies, que puede
 * usarse fuera de la transacción mientras se espera a Kafka.
 *
 * @param eventId              identificador estable del evento (igual en todos los intentos)
 * @param claimId              identificador de esta reclamación; fencing token de las actualizaciones
 * @param payload              JSON almacenado; puede contener datos personales y material cifrado
 * @param attempts             intentos contados, incluido el actual
 * @param lockedUntil          fin del lease
 * @param reclaimedAfterExpiry {@code true} si el evento estaba PROCESSING con lease vencido
 */
public record OutboxClaimedEvent(
    UUID eventId,
    UUID claimId,
    String eventType,
    int eventVersion,
    String aggregateType,
    String aggregateId,
    String topic,
    String partitionKey,
    String payload,
    int attempts,
    Instant lockedUntil,
    boolean reclaimedAfterExpiry
) {

    public OutboxClaimedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(claimId, "claimId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(partitionKey, "partitionKey");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(lockedUntil, "lockedUntil");
        if (attempts < 1) {
            throw new IllegalArgumentException("attempts debe ser al menos 1 en un evento reclamado");
        }
    }

    /** Sin payload ni clave de partición. */
    @Override
    public String toString() {
        return "OutboxClaimedEvent[eventId=" + eventId + ", claimId=" + claimId + ", eventType=" + eventType
            + ", eventVersion=" + eventVersion + ", aggregateType=" + aggregateType + ", topic=" + topic
            + ", attempts=" + attempts + ", lockedUntil=" + lockedUntil + "]";
    }
}
