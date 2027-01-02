package com.sanigest.company.dtos.view;

import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;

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

    public static InvitationView of(CompanyInvitation companyInvitation, Long companyId, Instant now) {
        return new InvitationView(companyInvitation.getId(), companyId, companyInvitation.getEmail(),
            companyInvitation.getRole(), companyInvitation.effectiveStatus(now),
            companyInvitation.getInvitedBy(), companyInvitation.getCreatedAt(), companyInvitation.getExpiresAt(),
            companyInvitation.getUpdatedAt(), companyInvitation.getResendCount(),
            companyInvitation.getLastSentAt(), companyInvitation.getAcceptedAt(), companyInvitation.getAcceptedBy(),
            companyInvitation.getRevokedAt(), companyInvitation.getRevokedBy(),
            companyInvitation.getDeclinedAt(), companyInvitation.getDeclinedBy());
    }

    /** Without the recipient's email. */
    @Override
    public String toString() {
        return "InvitationView[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
            + ", status=" + status + "]";
    }
}
