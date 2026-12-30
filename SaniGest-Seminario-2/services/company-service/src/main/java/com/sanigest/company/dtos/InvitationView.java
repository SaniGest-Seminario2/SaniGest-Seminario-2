package com.sanigest.company.dtos;

import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Invitation for administrative queries. {@code status} is the <b>effective</b> status at {@code now}. It
 * never contains the token, its hash or encrypted material.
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

    /** Without the recipient's email. */
    @Override
    public String toString() {
        return "InvitationView[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
            + ", status=" + status + "]";
    }
}
