package com.sanigest.company.dtos.view;

import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;

import java.time.Instant;
import java.util.UUID;

/** Membership for responses: only IDs, role, status and dates. Usable outside the transaction. */
public record MembershipView(UUID membershipId, Long companyId, UUID userId, CompanyRole role,
                             MembershipStatus status, Instant joinedAt, Instant updatedAt) {

    public static MembershipView of(CompanyMembership membership, Long companyId) {
        return new MembershipView(membership.getId(), companyId, membership.getUserId(), membership.getRole(),
            membership.getStatus(), membership.getCreatedAt(),
            membership.getUpdatedAt());
    }
}
