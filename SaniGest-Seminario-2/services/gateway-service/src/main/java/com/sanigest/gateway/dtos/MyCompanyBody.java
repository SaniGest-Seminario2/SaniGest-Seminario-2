package com.sanigest.gateway.dtos;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.gateway.openapi.Values;

import java.time.Instant;

/** The authenticated user's company with their role and the status of their membership (for the company selector). */
public record MyCompanyBody(
    long companyId,
    String companyName,
    String membershipId,
    @Values(of = CompanyRole.class) String role,
    @Values(of = MembershipStatus.class) String membershipStatus,
    Instant joinedAt
) {}
