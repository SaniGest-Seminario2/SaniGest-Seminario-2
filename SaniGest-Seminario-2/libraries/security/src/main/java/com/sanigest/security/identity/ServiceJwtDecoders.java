package com.sanigest.security.identity;

import java.util.Objects;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Service token decoder. It is independent of the user {@code JwtDecoder} (which requires {@code aud=sanigest-api})
 * and deliberately <b>not</b> a bean: if it were, Spring Boot would stop creating the user one. Same trust
 * (canonical issuer and the realm's JWKS), RS256 only.
 */
public final class ServiceJwtDecoders {

    private ServiceJwtDecoders() {}

    public static JwtDecoder fromJwkSetUri(String jwkSetUri, String issuer, String audience) {
        Objects.requireNonNull(jwkSetUri, "jwkSetUri");
        Objects.requireNonNull(issuer, "issuer");
        return withServiceValidators(NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
            .jwsAlgorithm(SignatureAlgorithm.RS256).build(), issuer, audience);
    }

    /** Applies the service token validations to an already built decoder (the tests use it too). */
    public static NimbusJwtDecoder withServiceValidators(NimbusJwtDecoder decoder, String issuer, String audience) {
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer), new ServiceTokenValidator(audience)));
        return decoder;
    }
}
