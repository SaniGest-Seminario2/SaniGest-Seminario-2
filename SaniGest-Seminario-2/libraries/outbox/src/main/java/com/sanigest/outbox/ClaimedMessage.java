package com.sanigest.outbox;

import java.util.Objects;
import java.util.UUID;

/**
 * Evento reclamado para publicar: copia inmutable de la fila que se usa fuera de la transacción.
 *
 * @param claimId  identificador de esta reclamación; las actualizaciones posteriores lo exigen (fencing token)
 * @param attempts intentos contados, incluido el actual
 */
public record ClaimedMessage(UUID eventId, UUID claimId, String eventType, String topic, String partitionKey,
                             String payload, int attempts) {
    public ClaimedMessage {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(claimId, "claimId");
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(partitionKey, "partitionKey");
        Objects.requireNonNull(payload, "payload");
    }

    /** Sin payload ni clave. */
    @Override
    public String toString() {
        return "ClaimedMessage[eventId=" + eventId + ", eventType=" + eventType + ", topic=" + topic
            + ", attempts=" + attempts + "]";
    }
}
