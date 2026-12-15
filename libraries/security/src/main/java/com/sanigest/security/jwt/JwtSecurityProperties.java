package com.sanigest.security.jwt;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Validación JWT compartida por los resource servers (gateway, user-service, company-service).
 * <p>
 * El valor por defecto es seguro: si un servicio olvida configurar la audiencia, igual exige {@code sanigest-api}
 * en lugar de aceptar cualquier token del realm.
 *
 * @param audience audiencia obligatoria en el claim {@code aud} de los access tokens de usuario
 */
@ConfigurationProperties("sanigest.security.jwt")
public record JwtSecurityProperties(@DefaultValue(JwtSecurityProperties.DEFAULT_AUDIENCE) String audience) {

    public static final String DEFAULT_AUDIENCE = "sanigest-api";

    public JwtSecurityProperties {
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("sanigest.security.jwt.audience es obligatoria");
        }
    }
}
