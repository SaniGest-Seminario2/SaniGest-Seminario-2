package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * A user's membership in a company. {@code userId} is User Service's internal UUID (not Keycloak's sub).
 * {@code firstName}, {@code lastName} and {@code email} only come in the list and are null if User Service did not
 * respond. Personal data: {@code toString()} does not include them.
 */
public record MembershipBody(String membershipId, long companyId, String userId, String role, String status,
                             Instant joinedAt, Instant updatedAt, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "MembershipBody[membershipId=" + membershipId + ", companyId=" + companyId + ", userId=" + userId
            + ", role=" + role + ", status=" + status + "]";
    }
}
