package com.sanigest.company.dtos;

import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Invitación para consultas administrativas. {@code status} es el estado <b>efectivo</b> en {@code now}. Nunca
 * contiene el token, su hash ni material cifrado.
 */
public record InvitationView(UUID invitationId, Long companyId, String email, CompanyRole role, InvitationStatus status,
                             UUID invitedBy, Instant createdAt, Instant expiresAt, Instant updatedAt, int resendCount,
                             Instant lastSentAt, Instant acceptedAt, UUID acceptedBy, Instant revokedAt,
                             UUID revokedBy, Instant declinedAt, UUID declinedBy) {

    public static InvitationView of(CompanyInvitation i, Long companyId, Instant now) {
        return new InvitationView(i.getId(), companyId, i.getEmail(), i.getRole(), i.effectiveStatus(now),
            i.getInvitedBy(), i.getCreatedAt(), i.getExpiresAt(), i.getUpdatedAt(), i.getResendCount(),
            i.getLastSentAt(), i.getAcceptedAt(), i.getAcceptedBy(), i.getRevokedAt(), i.getRevokedBy(),
            i.getDeclinedAt(), i.getDeclinedBy());
    }

    /** Sin el correo del destinatario. */
    @Override
    public String toString() {
        return "InvitationView[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
            + ", status=" + status + "]";
    }
}
