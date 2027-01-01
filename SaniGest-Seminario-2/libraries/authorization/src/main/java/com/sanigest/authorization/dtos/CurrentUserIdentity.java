package com.sanigest.authorization.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal UUID (User Service) of the authenticated user. It is not Keycloak's {@code sub}. It is not persisted as
 * such. {@code displayName} (first and last name, or the email of who has no name) is stored as
 * the visible author of what they record.
 */
public record CurrentUserIdentity(UUID userId, String displayName) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(displayName, "displayName");
    }
}
