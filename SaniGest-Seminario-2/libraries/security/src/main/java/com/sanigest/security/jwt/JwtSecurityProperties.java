package com.sanigest.security.jwt;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * JWT validation shared by the resource servers (gateway, user-service, company-service).
 * <p>
 * The default value is safe: if a service forgets to configure the audience, it still requires
 * {@code sanigest-api} instead of accepting any token from the realm.
 *
 * @param audience required audience in the {@code aud} claim of the user access tokens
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
