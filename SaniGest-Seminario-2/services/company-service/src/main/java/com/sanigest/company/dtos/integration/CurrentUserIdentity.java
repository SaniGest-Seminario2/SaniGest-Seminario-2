package com.sanigest.company.dtos.integration;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal identity of the authenticated user, resolved by User Service.
 * {@code userId} is SaniGest's internal UUID, not Keycloak's {@code sub}. It is not persisted.
 */
public record CurrentUserIdentity(UUID userId, String email, boolean emailVerified) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(email, "email");
    }
}
