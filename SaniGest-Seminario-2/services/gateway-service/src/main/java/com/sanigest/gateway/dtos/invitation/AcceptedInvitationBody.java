package com.sanigest.gateway.dtos.invitation;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

/**
 * REST representation of an accepted invitation. Metadata only: never the token, its hash, encrypted material, the
 * link or the JWT. {@code membershipStatus} is the membership's current status; {@code userId} is User Service's
 * internal UUID.
 */
public record AcceptedInvitationBody(
    String invitationId,
    String membershipId,
    Long companyId,
    String userId,
    @AllowedValues(of = CompanyRole.class) String role,
    @AllowedValues(of = MembershipStatus.class) String membershipStatus,
    @AllowedValues(of = InvitationStatus.class) String invitationStatus,
    Instant acceptedAt
) {}
