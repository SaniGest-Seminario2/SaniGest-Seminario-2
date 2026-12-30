package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * REST representation of a freshly recorded invitation. Metadata only: never the token, its hash, encrypted
 * material or the invitation link. {@code status} is the invitation's status, not that of the email's delivery.
 */
public record CompanyInvitationBody(
    String id,
    Long companyId,
    String email,
    String role,
    String status,
    String invitedBy,
    Instant createdAt,
    Instant expiresAt
) {}
