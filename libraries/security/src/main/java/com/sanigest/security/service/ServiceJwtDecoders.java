package com.sanigest.security.service;

import java.util.Objects;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Decoder de tokens de servicio. Es independiente del {@code JwtDecoder} de usuarios (que exige
 * {@code aud=sanigest-api}) y deliberadamente <b>no</b> es un bean: si lo fuera, Spring Boot dejaría de crear el de
 * usuarios. Misma confianza (emisor canónico y JWKS del realm), RS256 únicamente.
 */
public final class ServiceJwtDecoders {

    private ServiceJwtDecoders() {}

    public static JwtDecoder fromJwkSetUri(String jwkSetUri, String issuer, String audience) {
        Objects.requireNonNull(jwkSetUri, "jwkSetUri");
        Objects.requireNonNull(issuer, "issuer");
        return withServiceValidators(NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
            .jwsAlgorithm(SignatureAlgorithm.RS256).build(), issuer, audience);
    }

    /** Aplica las validaciones de token de servicio a un decoder ya construido (también lo usan las pruebas). */
    public static NimbusJwtDecoder withServiceValidators(NimbusJwtDecoder decoder, String issuer, String audience) {
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer), new ServiceTokenValidator(audience)));
        return decoder;
    }
}
