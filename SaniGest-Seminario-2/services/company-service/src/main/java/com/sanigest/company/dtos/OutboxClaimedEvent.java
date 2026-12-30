package com.sanigest.company.dtos;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Event claimed for publication: an immutable copy of the row, without JPA entities or proxies, that can
 * be used outside the transaction while waiting for Kafka.
 *
 * @param eventId              the event's stable identifier (the same on every attempt)
 * @param claimId              identifier of this claim; fencing token of the updates
 * @param payload              stored JSON; it may contain personal data and encrypted material
 * @param attempts             attempts counted, including the current one
 * @param lockedUntil          end of the lease
 * @param reclaimedAfterExpiry {@code true} if the event was PROCESSING with an expired lease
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

    /** Without payload or partition key. */
    @Override
    public String toString() {
        return "OutboxClaimedEvent[eventId=" + eventId + ", claimId=" + claimId + ", eventType=" + eventType
            + ", eventVersion=" + eventVersion + ", aggregateType=" + aggregateType + ", topic=" + topic
            + ", attempts=" + attempts + ", lockedUntil=" + lockedUntil + "]";
    }
}
