package com.sanigest.contract.company.event;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

/**
 * Metadatos inmutables a los que se vincula el token cifrado (AAD de AES-GCM). Si cualquiera cambia, el
 * descifrado falla.
 * <p>
 * <b>Codificación canónica v1</b> ({@link #toAad()}): una secuencia de campos, cada uno como
 * <i>longitud (entero de 4 bytes, big-endian)</i> seguida de sus <i>bytes UTF-8</i>, en este orden:
 * <ol>
 *   <li>la etiqueta {@value #AAD_LABEL}</li>
 *   <li>{@code eventId} (UUID en minúsculas, forma canónica de 36 caracteres)</li>
 *   <li>{@code invitationId} (ídem)</li>
 *   <li>{@code companyId} (decimal, sin ceros a la izquierda)</li>
 *   <li>{@code recipientEmail} (tal como viaja en el evento, ya normalizado)</li>
 *   <li>{@code eventType}</li>
 *   <li>{@code eventVersion} (decimal)</li>
 *   <li>{@code role}</li>
 *   <li>{@code expiresAt} ({@link DateTimeFormatter#ISO_INSTANT}, UTC)</li>
 * </ol>
 * El prefijo de longitud evita ambigüedades entre campos (no hay separadores que escapar).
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

    /** Contexto del evento v1 que se va a crear. */
    public static InvitationEncryptionContext forCreatedEvent(UUID eventId, CompanyInvitationCreatedEvent.Data data) {
        return new InvitationEncryptionContext(eventId, data.invitationId(), data.companyId(), data.recipientEmail(),
            CompanyInvitationCreatedEvent.EVENT_TYPE, CompanyInvitationCreatedEvent.EVENT_VERSION, data.role(),
            data.expiresAt());
    }

    /** Contexto reconstruido por el consumidor a partir del evento recibido. */
    public static InvitationEncryptionContext of(CompanyInvitationCreatedEvent event) {
        var data = event.data();
        return new InvitationEncryptionContext(event.eventId(), data.invitationId(), data.companyId(),
            data.recipientEmail(), event.eventType(), event.eventVersion(), data.role(), data.expiresAt());
    }

    /** Bytes AAD según la codificación canónica v1. */
    public byte[] toAad() {
        var out = new ByteArrayOutputStream();
        field(out, AAD_LABEL);
        field(out, eventId.toString());
        field(out, invitationId.toString());
        field(out, Long.toString(companyId));
        field(out, recipientEmail);
        field(out, eventType);
        field(out, Integer.toString(eventVersion));
        field(out, role);
        field(out, DateTimeFormatter.ISO_INSTANT.format(expiresAt));
        return out.toByteArray();
    }

    private static void field(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeBytes(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        out.writeBytes(bytes);
    }

    /** Sin el correo del destinatario. */
    @Override
    public String toString() {
        return "InvitationEncryptionContext[eventId=" + eventId + ", invitationId=" + invitationId + ", companyId="
            + companyId + ", eventType=" + eventType + ", eventVersion=" + eventVersion + ", role=" + role
            + ", expiresAt=" + expiresAt + "]";
    }
}
