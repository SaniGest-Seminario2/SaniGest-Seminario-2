package com.sanigest.gateway.dtos.company;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

/**
 * The authenticated user's company with their role and the status of their membership (for the company selector).
 * {@code language} is the company's: the application uses it if the user has not chosen theirs. {@code country}: ISO 3166-1
 * alpha-2; the DGII's modules are only for Dominican companies.
 */
public record MyCompanyBody(
    long companyId,
    String companyName,
    String membershipId,
    @AllowedValues(of = CompanyRole.class) String role,
    @AllowedValues(of = MembershipStatus.class) String membershipStatus,
    Instant joinedAt,
    @AllowedValues({"es-DO", "en-US"}) String language,
    String country
) {}
