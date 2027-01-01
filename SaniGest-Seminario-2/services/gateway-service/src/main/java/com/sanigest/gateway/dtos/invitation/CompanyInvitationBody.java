package com.sanigest.gateway.dtos.invitation;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

/**
 * REST representation of a freshly recorded invitation. Metadata only: never the token, its hash, encrypted
 * material or the invitation link. {@code status} is the invitation's status, not that of the email's delivery.
 */
public record CompanyInvitationBody(
    String id,
    Long companyId,
    String email,
    @AllowedValues(of = CompanyRole.class) String role,
    @AllowedValues(of = InvitationStatus.class) String status,
    String invitedBy,
    Instant createdAt,
    Instant expiresAt
) {}
