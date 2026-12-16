package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Membresía de un usuario en una empresa. {@code userId} es el UUID interno de User Service (no el sub de Keycloak).
 * {@code firstName}, {@code lastName} y {@code email} solo vienen en el listado y son nulos si User Service no
 * respondió. Datos personales: {@code toString()} no los incluye.
 */
public record MembershipBody(String membershipId, long companyId, String userId, String role, String status,
                             Instant joinedAt, Instant updatedAt, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "MembershipBody[membershipId=" + membershipId + ", companyId=" + companyId + ", userId=" + userId
            + ", role=" + role + ", status=" + status + "]";
    }
}
