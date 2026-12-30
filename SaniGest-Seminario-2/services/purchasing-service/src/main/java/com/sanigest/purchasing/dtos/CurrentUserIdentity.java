package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal UUID (User Service) of the authenticated user. It is not Keycloak's {@code sub}. It is not persisted as
 * such. {@code displayName} (first and last name) is stored as the visible author of a supplier payment; it may be
 * {@code null} (a cache entry from before this field).
 */
public record CurrentUserIdentity(UUID userId, String displayName) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
    }

    public CurrentUserIdentity(UUID userId) {
        this(userId, null);
    }
}
