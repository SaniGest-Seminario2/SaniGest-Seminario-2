package com.sanigest.company.dtos;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

/** Membership for responses: only IDs, role, status and dates. Usable outside the transaction. */
public record MembershipView(UUID membershipId, Long companyId, UUID userId, CompanyRole role,
                             MembershipStatus status, Instant joinedAt, Instant updatedAt) {

    public static MembershipView of(CompanyMembership m, Long companyId) {
        return new MembershipView(m.getId(), companyId, m.getUserId(), m.getRole(), m.getStatus(), m.getCreatedAt(),
            m.getUpdatedAt());
    }
}
