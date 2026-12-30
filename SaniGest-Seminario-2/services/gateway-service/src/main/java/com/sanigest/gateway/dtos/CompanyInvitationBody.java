package com.sanigest.gateway.dtos;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;

/**
 * REST representation of a freshly recorded invitation. Metadata only: never the token, its hash, encrypted
 * material or the invitation link. {@code status} is the invitation's status, not that of the email's delivery.
 */
public record CompanyInvitationBody(
    String id,
    Long companyId,
    String email,
    @Values(of = CompanyRole.class) String role,
    @Values(of = InvitationStatus.class) String status,
    String invitedBy,
    Instant createdAt,
    Instant expiresAt
) {}
