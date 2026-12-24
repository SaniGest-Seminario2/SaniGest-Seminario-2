package com.sanigest.user.config;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Cliente confidencial con el que User Service comprueba y cambia contraseñas en Keycloak (docs/user-profile.md). El
 * secreto llega por variable de entorno y no tiene valor por defecto.
 *
 * @param serverUrl raíz de Keycloak, sin {@code /realms} ni barra final
 * @param timeout   límite de cada petición; un cambio hace varias y todas deben caber en el deadline del Gateway
 */
@ConfigurationProperties("sanigest.keycloak")
public record KeycloakAccountProperties(URI serverUrl, String realm, String clientId, String clientSecret,
                                        @DefaultValue("3s") Duration timeout) {

    public KeycloakAccountProperties {
        Objects.requireNonNull(serverUrl, "sanigest.keycloak.server-url es obligatorio");
        requireText(realm, "realm");
        requireText(clientId, "client-id");
        requireText(clientSecret, "client-secret");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("sanigest.keycloak." + name + " es obligatorio");
        }
    }

    /** Sin el secreto. */
    @Override
    public String toString() {
        return "KeycloakAccountProperties[serverUrl=" + serverUrl + ", realm=" + realm + ", clientId=" + clientId + "]";
    }
}
