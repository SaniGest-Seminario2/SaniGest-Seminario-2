package com.sanigest.security.jwt;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;

/**
 * Registers {@link AccessTokenValidator} as a bean. Spring Boot's autoconfiguration (servlet and reactive) adds
 * every {@code OAuth2TokenValidator<Jwt>} bean to the default validators of the {@code JwtDecoder} it creates from
 * {@code issuer-uri}/{@code jwk-set-uri}: signature (only {@code jws-algorithms}, RS256 by default),
 * {@code exp}/{@code nbf} with 60 s of tolerance and issuer. {@code GrpcAuthenticationInterceptor} uses the same
 * decoder, so HTTP and gRPC apply exactly the same rules.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(JwtSecurityProperties.class)
public class JwtValidationConfig {

    @Bean
    AccessTokenValidator sanigestAccessTokenValidator(JwtSecurityProperties properties) {
        return new AccessTokenValidator(properties.audience());
    }

    /**
     * Full validator (issuer, validity and SaniGest rules) for whoever builds their own decoder, for example in
     * tests. The services use the autoconfigured decoder.
     */
    public static OAuth2TokenValidator<Jwt> accessTokenValidator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
            new AccessTokenValidator(audience));
    }
}
