package com.sanigest.customer.dtos;

import java.util.Objects;
import java.util.UUID;

/** Internal UUID (User Service) of the authenticated user. It is not Keycloak's {@code sub}. It is not persisted as such. */
public record CurrentUserIdentity(UUID userId) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
    }
}
