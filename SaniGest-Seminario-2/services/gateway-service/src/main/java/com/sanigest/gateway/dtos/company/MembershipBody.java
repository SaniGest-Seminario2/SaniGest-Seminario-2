package com.sanigest.gateway.dtos.company;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * A user's membership in a company. {@code userId} is User Service's internal UUID (not Keycloak's sub).
 * {@code firstName}, {@code lastName} and {@code email} only come in the list and are null if User Service did not
 * respond. Personal data: {@code toString()} does not include them.
 */
public record MembershipBody(
    String membershipId,
    long companyId,
    String userId,
    @AllowedValues(of = CompanyRole.class) String role,
    @AllowedValues(of = MembershipStatus.class) String status,
    Instant joinedAt,
    Instant updatedAt,
    @Nullable String firstName,
    @Nullable String lastName,
    @Nullable String email
) {

    @Override
    public String toString() {
        return "MembershipBody[membershipId=" + membershipId + ", companyId=" + companyId + ", userId=" + userId
            + ", role=" + role + ", status=" + status + "]";
    }
}
