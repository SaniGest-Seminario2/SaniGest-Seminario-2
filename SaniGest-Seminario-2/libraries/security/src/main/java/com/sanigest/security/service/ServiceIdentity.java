package com.sanigest.security.service;

import java.util.Objects;
import java.util.Set;

/**
 * Identidad de un servicio que llama por gRPC, obtenida de un token client credentials ya validado. {@code clientId}
 * es el claim {@code azp}: el cliente confidencial de Keycloak de ese servicio. Nunca contiene el token.
 */
public record ServiceIdentity(String clientId, Set<String> scopes) {

    public ServiceIdentity {
        Objects.requireNonNull(clientId, "clientId");
        scopes = Set.copyOf(scopes);
    }
}
