package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Membresía de un usuario en una empresa. {@code userId} es el UUID interno de User Service (no el sub de Keycloak). */
public record MembershipBody(String membershipId, long companyId, String userId, String role, String status,
                             Instant joinedAt, Instant updatedAt) {}
