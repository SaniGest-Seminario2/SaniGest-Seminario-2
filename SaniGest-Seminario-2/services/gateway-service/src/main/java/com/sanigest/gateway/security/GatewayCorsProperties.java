package com.sanigest.gateway.security;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Orígenes de navegador autorizados a llamar al gateway. No admite comodines: un {@code *} junto con un token en
 * {@code Authorization} permitiría a cualquier sitio usar la API desde el navegador de un usuario autenticado si el
 * token llegara a exponerse en la página.
 *
 * @param allowedOrigins orígenes exactos ({@code esquema://host[:puerto]})
 * @param maxAge         caché de la respuesta preflight en el navegador
 */
@ConfigurationProperties("gateway.cors")
public record GatewayCorsProperties(
    @DefaultValue("http://localhost:3000") List<String> allowedOrigins,
    @DefaultValue("30m") Duration maxAge
) {

    public GatewayCorsProperties {
        allowedOrigins = List.copyOf(allowedOrigins);
        for (String origin : allowedOrigins) {
            if (origin == null || origin.isBlank() || origin.contains("*") || origin.endsWith("/")) {
                throw new IllegalArgumentException("gateway.cors.allowed-origins: origen inválido");
            }
        }
        if (maxAge == null || maxAge.isNegative()) {
            throw new IllegalArgumentException("gateway.cors.max-age debe ser positivo");
        }
    }
}
