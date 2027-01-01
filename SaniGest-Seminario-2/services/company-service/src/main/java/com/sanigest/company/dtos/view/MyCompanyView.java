package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

/** Company the authenticated user belongs to, with its country, its language and their membership in it. */
public record MyCompanyView(Long companyId, String companyName, UUID membershipId, CompanyRole role,
                            MembershipStatus membershipStatus, Instant joinedAt, String country, String language) {
}
