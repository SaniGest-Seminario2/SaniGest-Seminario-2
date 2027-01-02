package com.sanigest.gateway.dtos.invitation;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Invitation with its life cycle, for administrators with read permission. {@code status} is the effective status
 * (an expired PENDING one is reported as EXPIRED). It never includes the token or its hash.
 */
public record InvitationDetailBody(
    String id,
    long companyId,
    String email,
    @AllowedValues(of = CompanyRole.class) String role,
    @AllowedValues(of = InvitationStatus.class) String status,
    String invitedBy,
    Instant createdAt,
    Instant expiresAt,
    Instant updatedAt,
    int resendCount,
    @Nullable Instant lastSentAt,
    @Nullable Instant acceptedAt,
    @Nullable String acceptedBy,
    @Nullable Instant revokedAt,
    @Nullable String revokedBy,
    @Nullable Instant declinedAt,
    @Nullable String declinedBy
) {

    /** Without the invitee's email. */
    @Override
    public String toString() {
        return "InvitationDetailBody[id=" + id + ", companyId=" + companyId + ", role=" + role + ", status=" + status + "]";
    }
}
