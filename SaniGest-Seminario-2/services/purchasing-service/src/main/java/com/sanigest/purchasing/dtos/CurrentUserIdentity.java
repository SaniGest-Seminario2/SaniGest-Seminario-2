package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * UUID interno (User Service) del usuario autenticado. No es el {@code sub} de Keycloak. No se persiste como tal.
 * {@code displayName} (nombre y apellido) se guarda como autor visible de un pago a proveedor; puede ser {@code null}
 * (una entrada de caché anterior a este campo).
 */
public record CurrentUserIdentity(UUID userId, String displayName) {

    public CurrentUserIdentity {
        Objects.requireNonNull(userId, "userId");
    }

    public CurrentUserIdentity(UUID userId) {
        this(userId, null);
    }
}
