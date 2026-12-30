package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The invitation reached a terminal state (revoked, accepted or declined): no email pending delivery for it is still
 * useful.
 *
 * <p>It is published to the same topic as {@link CompanyInvitationCreatedEvent} and with the same partition key
 * (invitationId). The closing is final, because a terminal invitation never goes back to PENDING and rejoining requires
 * a new invitation with another id. That is why the consumer can apply it in any order relative to the delivery
 * events: one that arrives after the closing is born cancelled.
 *
 * <p>It carries no email, token or encrypted material.
 */
public record CompanyInvitationClosedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.invitation.closed";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;

    /** Reason for the closing. A value unknown to the consumer is treated as an invalid message (quarantine). */
    public enum Reason { REVOKED, ACCEPTED, DECLINED }

    public record Data(UUID invitationId, long companyId, Reason reason) {
        public Data {
            Objects.requireNonNull(invitationId, "invitationId");
            Objects.requireNonNull(reason, "reason");
        }
    }

    public CompanyInvitationClosedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static CompanyInvitationClosedEvent of(UUID eventId, Instant occurredAt, Data data) {
        return new CompanyInvitationClosedEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt,
            CompanyInvitationCreatedEvent.AGGREGATE_TYPE, data.invitationId().toString(), data);
    }

    @Override
    public String id() {
        return eventId.toString();
    }
}
