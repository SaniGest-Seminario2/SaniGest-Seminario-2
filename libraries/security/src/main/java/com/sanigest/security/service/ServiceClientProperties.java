package com.sanigest.security.service;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Credenciales client credentials <b>salientes</b> de este servicio: un cliente confidencial propio en Keycloak (nunca
 * compartido con otro servicio). El secreto llega por variable de entorno y no tiene valor por defecto.
 *
 * @param refreshSkew  margen antes de {@code exp} en el que el token se renueva
 * @param timeout      límite de la solicitud HTTP al endpoint de tokens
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

    /** Sin el secreto. */
    @Override
    public String toString() {
        return "ServiceClientProperties[clientId=" + clientId + ", tokenUri=" + tokenUri + "]";
    }
}
