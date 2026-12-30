package com.sanigest.gateway.dtos;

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
    String role,
    String membershipStatus,
    String invitationStatus,
    Instant acceptedAt
) {}
