package com.sanigest.contract.company.event;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable metadata the encrypted token is bound to (AES-GCM's AAD). If any of it changes, decryption
 * fails.
 * <p>
 * <b>Canonical encoding v1</b> ({@link #toAad()}): a sequence of fields, each one as <i>length (4-byte
 * integer, big-endian)</i> followed by its <i>UTF-8 bytes</i>, in this order:
 * <ol>
 *   <li>the label {@value #AAD_LABEL}</li>
 *   <li>{@code eventId} (lowercase UUID, canonical 36-character form)</li>
 *   <li>{@code invitationId} (same)</li>
 *   <li>{@code companyId} (decimal, no leading zeros)</li>
 *   <li>{@code recipientEmail} (as it travels in the event, already normalized)</li>
 *   <li>{@code eventType}</li>
 *   <li>{@code eventVersion} (decimal)</li>
 *   <li>{@code role}</li>
 *   <li>{@code expiresAt} ({@link DateTimeFormatter#ISO_INSTANT}, UTC)</li>
 * </ol>
 * The length prefix avoids ambiguities between fields (there are no separators to escape).
 */
public record InvitationEncryptionContext(
    UUID eventId,
    UUID invitationId,
    long companyId,
    String recipientEmail,
    String eventType,
    int eventVersion,
    String role,
    Instant expiresAt
) {

    public static final String AAD_LABEL = "sanigest:company.invitation.token:aad:v1";

    public InvitationEncryptionContext {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(invitationId, "invitationId");
        Objects.requireNonNull(recipientEmail, "recipientEmail");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(expiresAt, "expiresAt");
    }

    /** Context of the v1 event about to be created. */
    public static InvitationEncryptionContext forCreatedEvent(UUID eventId, CompanyInvitationCreatedEvent.Data data) {
        return new InvitationEncryptionContext(eventId, data.invitationId(), data.companyId(), data.recipientEmail(),
            CompanyInvitationCreatedEvent.EVENT_TYPE, CompanyInvitationCreatedEvent.EVENT_VERSION, data.role(),
            data.expiresAt());
    }

    /** Context rebuilt by the consumer from the received event. */
    public static InvitationEncryptionContext of(CompanyInvitationCreatedEvent event) {
        var data = event.data();
        return new InvitationEncryptionContext(event.eventId(), data.invitationId(), data.companyId(),
            data.recipientEmail(), event.eventType(), event.eventVersion(), data.role(), data.expiresAt());
    }

    /** AAD bytes according to the canonical encoding v1. */
    public byte[] toAad() {
        var out = new ByteArrayOutputStream();
        writeField(out, AAD_LABEL);
        writeField(out, eventId.toString());
        writeField(out, invitationId.toString());
        writeField(out, Long.toString(companyId));
        writeField(out, recipientEmail);
        writeField(out, eventType);
        writeField(out, Integer.toString(eventVersion));
        writeField(out, role);
        writeField(out, DateTimeFormatter.ISO_INSTANT.format(expiresAt));
        return out.toByteArray();
    }

    private static void writeField(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        out.writeBytes(bytes);
    }

    /** Without the recipient's email. */
    @Override
    public String toString() {
        return "InvitationEncryptionContext[eventId=" + eventId + ", invitationId=" + invitationId + ", companyId="
            + companyId + ", eventType=" + eventType + ", eventVersion=" + eventVersion + ", role=" + role
            + ", expiresAt=" + expiresAt + "]";
    }
}
