package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/** UUID interno (User Service) del usuario autenticado. No es el {@code sub} de Keycloak. No se persiste como tal. */
public record CurrentUserIdentity(UUID userId) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
    }
}
