package com.sanigest.security.service;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * <b>Outgoing</b> client credentials of this service: its own confidential client in Keycloak (never shared with
 * another service). The secret comes from an environment variable and has no default value.
 *
 * @param refreshSkew  margin before {@code exp} in which the token is renewed
 * @param timeout      limit of the HTTP request to the token endpoint
 */
@ConfigurationProperties("sanigest.security.service-client")
public record ServiceClientProperties(String clientId, String clientSecret, URI tokenUri,
                                      @DefaultValue("60s") Duration refreshSkew,
                                      @DefaultValue("5s") Duration timeout) {

    public ServiceClientProperties {
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("sanigest.security.service-client.client-id es obligatorio");
        }
        if (clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalArgumentException("sanigest.security.service-client.client-secret es obligatorio");
        }
        Objects.requireNonNull(tokenUri, "sanigest.security.service-client.token-uri es obligatorio");
        if (!"https".equals(tokenUri.getScheme()) && !"http".equals(tokenUri.getScheme())) {
            throw new IllegalArgumentException("sanigest.security.service-client.token-uri debe ser http(s)");
        }
        if (refreshSkew.isNegative() || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("refresh-skew y timeout deben ser positivos");
        }
    }

    /** Without the secret. */
    @Override
    public String toString() {
        return "ServiceClientProperties[clientId=" + clientId + ", tokenUri=" + tokenUri + "]";
    }
}
