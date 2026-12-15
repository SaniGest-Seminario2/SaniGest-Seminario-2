package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Resultado interno de crear una invitación: solo metadatos. No contiene el token, su hash ni material
 * cifrado; el secreto viaja únicamente, cifrado, en el evento del outbox. No es un contrato REST ni Protobuf.
 */
public record CreatedCompanyInvitation(
    UUID invitationId,
    Long companyId,
    String email,
    CompanyRole role,
    InvitationStatus status,
    UUID invitedBy,
    Instant createdAt,
    Instant expiresAt
) {
    /** Sin el correo del destinatario. */
    @Override
    public String toString() {
        return "CreatedCompanyInvitation[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
            + ", status=" + status + ", expiresAt=" + expiresAt + "]";
    }
}
