package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

/** Company the authenticated user belongs to, with its country, its language and their membership in it. */
public record MyCompanyView(Long companyId, String companyName, UUID membershipId, CompanyRole role,
                            MembershipStatus membershipStatus, Instant joinedAt, String country, String language) {
}
