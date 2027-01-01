package com.sanigest.user.config.properties;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Confidential client with which User Service checks and changes passwords in Keycloak (docs/user-profile.md). The
 * secret arrives through an environment variable and has no default value.
 *
 * @param serverUrl Keycloak's root, without {@code /realms} or a trailing slash
 * @param timeout   limit of each request; a change makes several and all of them must fit in the Gateway's deadline
 */
@ConfigurationProperties("sanigest.keycloak")
public record KeycloakAccountProperties(URI serverUrl, String realm, String clientId, String clientSecret,
                                        @DefaultValue("3s") Duration timeout) {

    public KeycloakAccountProperties {
        Objects.requireNonNull(serverUrl, "sanigest.keycloak.server-url is required");
        requireText(realm, "realm");
        requireText(clientId, "client-id");
        requireText(clientSecret, "client-secret");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("sanigest.keycloak." + name + " is required");
        }
    }

    /** Without the secret. */
    @Override
    public String toString() {
        return "KeycloakAccountProperties[serverUrl=" + serverUrl + ", realm=" + realm + ", clientId=" + clientId + "]";
    }
}
