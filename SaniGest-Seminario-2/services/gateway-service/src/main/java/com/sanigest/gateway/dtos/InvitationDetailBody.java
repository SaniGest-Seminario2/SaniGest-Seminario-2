package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Invitation with its life cycle, for administrators with read permission. {@code status} is the effective status
 * (an expired PENDING one is reported as EXPIRED). It never includes the token or its hash.
 */
public record InvitationDetailBody(String id, long companyId, String email, String role, String status,
                                   String invitedBy, Instant createdAt, Instant expiresAt, Instant updatedAt,
                                   int resendCount, Instant lastSentAt, Instant acceptedAt, String acceptedBy,
                                   Instant revokedAt, String revokedBy, Instant declinedAt, String declinedBy) {

    /** Without the invitee's email. */
    @Override
    public String toString() {
        return "InvitationDetailBody[id=" + id + ", companyId=" + companyId + ", role=" + role + ", status=" + status + "]";
    }
}
