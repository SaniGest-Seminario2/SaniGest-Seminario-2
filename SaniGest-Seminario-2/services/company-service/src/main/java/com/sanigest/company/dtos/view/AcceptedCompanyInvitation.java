package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Internal result of accepting an invitation: metadata only, without token, hash or email. It is not a REST or
 * Protobuf contract. {@code membershipStatus} is the membership's <b>current</b> status (an idempotent repetition
 * does not present it as ACTIVE if it was suspended later).
 *
 * @param replayed {@code true} if this same user had already accepted the invitation and there were no new effects
 */
public record AcceptedCompanyInvitation(
    UUID invitationId,
    UUID membershipId,
    Long companyId,
    UUID userId,
    CompanyRole role,
    MembershipStatus membershipStatus,
    InvitationStatus invitationStatus,
    Instant acceptedAt,
    boolean replayed
) {
    public AcceptedCompanyInvitation {
        Objects.requireNonNull(invitationId, "invitationId");
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(membershipStatus, "membershipStatus");
        Objects.requireNonNull(invitationStatus, "invitationStatus");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
    }
}
