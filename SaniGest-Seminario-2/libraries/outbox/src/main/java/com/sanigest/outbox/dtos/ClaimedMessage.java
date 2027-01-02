package com.sanigest.outbox.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Event claimed for publishing: immutable copy of the row that is used outside the transaction.
 *
 * @param claimId  identifier of this claim; later updates require it (fencing token)
 * @param attempts attempts counted, including the current one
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

    /** No payload or key. */
    @Override
    public String toString() {
        return "ClaimedMessage[eventId=" + eventId + ", eventType=" + eventType + ", topic=" + topic
            + ", attempts=" + attempts + "]";
    }
}
