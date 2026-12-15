package com.sanigest.company.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Identidad interna del usuario autenticado, resuelta por User Service.
 * {@code userId} es el UUID interno de SaniGest, no el {@code sub} de Keycloak. No se persiste.
 */
public record CurrentUserIdentity(UUID userId, String email, boolean emailVerified) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(email, "email");
    }
}
