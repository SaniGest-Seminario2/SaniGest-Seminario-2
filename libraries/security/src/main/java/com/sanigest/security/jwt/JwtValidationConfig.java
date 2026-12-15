package com.sanigest.security.jwt;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;

/**
 * Registra {@link AccessTokenValidator} como bean. La autoconfiguración de Spring Boot (servlet y reactiva) agrega
 * todos los beans {@code OAuth2TokenValidator<Jwt>} a los validadores por defecto del {@code JwtDecoder} que crea
 * a partir de {@code issuer-uri}/{@code jwk-set-uri}: firma (solo {@code jws-algorithms}, RS256 por defecto),
 * {@code exp}/{@code nbf} con 60 s de tolerancia e issuer. El mismo decoder lo usa
 * {@code GrpcAuthenticationInterceptor}, de modo que HTTP y gRPC aplican exactamente las mismas reglas.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtSecurityProperties.class)
public class JwtValidationConfig {

    @Bean
    AccessTokenValidator sanigestAccessTokenValidator(JwtSecurityProperties properties) {
        return new AccessTokenValidator(properties.audience());
    }

    /**
     * Validador completo (issuer, vigencia y reglas SaniGest) para quien construya su propio decoder, por ejemplo
     * en pruebas. Los servicios usan el decoder autoconfigurado.
     */
    public static OAuth2TokenValidator<Jwt> accessTokenValidator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
            new AccessTokenValidator(audience));
    }
}
