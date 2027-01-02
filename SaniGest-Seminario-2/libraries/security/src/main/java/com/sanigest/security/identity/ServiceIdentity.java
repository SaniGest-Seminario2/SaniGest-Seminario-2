package com.sanigest.security.identity;

import java.util.Objects;
import java.util.Set;

/**
 * Identity of a service calling over gRPC, obtained from an already validated client credentials token.
 * {@code clientId} is the {@code azp} claim: that service's confidential Keycloak client. It never contains the
 * token.
 */
public record ServiceIdentity(String clientId, Set<String> scopes) {

    public ServiceIdentity {
        Objects.requireNonNull(clientId, "clientId");
        scopes = Set.copyOf(scopes);
    }
}
