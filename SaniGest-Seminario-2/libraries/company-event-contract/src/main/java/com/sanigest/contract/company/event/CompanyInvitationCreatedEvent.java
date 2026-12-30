package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Event {@value #LOGICAL_NAME}: a company invitation was created and must be delivered to the recipient.
 * <p>
 * {@code eventId} is stable: it is kept across all publishing retries and allows idempotent consumers.
 * {@code aggregateId} is the invitation's id. The token travels only encrypted ({@code protectedToken})
 * and bound through AAD to this event's metadata.
 * <p>
 * JSON format: ISO-8601 dates in UTC, UUIDs as text, {@code role} as the role's name.
 */
public record CompanyInvitationCreatedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data,
    EncryptedInvitationToken protectedToken
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.invitation.created";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "COMPANY_INVITATION";

    /**
     * Roles an invitation can carry ({@code data.role}). OWNER is never invited. Company Service checks in its
     * tests that it matches its delegable roles; consumers reject any other.
     */
    public static final Set<String> INVITABLE_ROLES =
        Set.of("ADMIN", "BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER");

    /**
     * Business data needed for the notification. No secrets.
     *
     * @param language language of the email ({@code es-DO}, {@code en-US}): that of the company's settings. {@code null}
     * in events from before this field. It is not part of the token's AAD.
     */
    public record Data(
        UUID invitationId,
        long companyId,
        String companyName,
        String recipientEmail,
        String role,
        UUID invitedBy,
        Instant expiresAt,
        String language
    ) {
        public Data {
            Objects.requireNonNull(invitationId, "invitationId");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(invitedBy, "invitedBy");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        /** No language: Notification Service's default. */
        public Data(UUID invitationId, long companyId, String companyName, String recipientEmail, String role,
                    UUID invitedBy, Instant expiresAt) {
            this(invitationId, companyId, companyName, recipientEmail, role, invitedBy, expiresAt, null);
        }

        /** Without the recipient's email. */
        @Override
        public String toString() {
            return "Data[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
                + ", expiresAt=" + expiresAt + "]";
        }
    }

    public CompanyInvitationCreatedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(protectedToken, "protectedToken");
    }

    /** Creates the v1 event with the fixed metadata and {@code aggregateId = data.invitationId}. */
    public static CompanyInvitationCreatedEvent of(UUID eventId, Instant occurredAt, Data data,
                                                   EncryptedInvitationToken protectedToken) {
        return new CompanyInvitationCreatedEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, AGGREGATE_TYPE,
            data.invitationId().toString(), data, protectedToken);
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** No email or encrypted material. */
    @Override
    public String toString() {
        return "CompanyInvitationCreatedEvent[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion="
            + eventVersion + ", aggregateId=" + aggregateId + ", data=" + data + ", protectedToken=" + protectedToken + "]";
    }
}
