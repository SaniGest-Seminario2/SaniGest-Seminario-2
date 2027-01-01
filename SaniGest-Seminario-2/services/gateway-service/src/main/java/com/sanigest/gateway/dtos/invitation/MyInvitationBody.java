package com.sanigest.gateway.dtos.invitation;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

/** Pending invitation addressed to the authenticated user. Accepting it still requires the email's link (token). */
public record MyInvitationBody(
    String invitationId,
    long companyId,
    String companyName,
    @AllowedValues(of = CompanyRole.class) String role,
    Instant createdAt,
    Instant expiresAt
) {}
