package com.sanigest.security.identity;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sanigest.security.jwt.AccessTokenValidator;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.function.UnaryOperator;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Ephemeral RSA keys and signed tokens to test service authentication without Keycloak. */
public final class ServiceAuthTestSupport {

    static final String ISSUER = "http://localhost:8080/realms/sanigest";
    static final String USER_AUDIENCE = "sanigest-api";
    static final String USER_SERVICE_AUDIENCE = "sanigest-user-service";
    static final String USER_SCOPE = "sanigest.user.delegated";
    static final String GATEWAY = "sanigest-gateway-service";
    static final String COMPANY = "sanigest-company-service";

    public final KeyPair keys = generate();
    public final KeyPair foreignKeys = generate();

    public JwtDecoder serviceDecoder() {
        return ServiceJwtDecoders.withServiceValidators(
            NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build(), ISSUER, USER_SERVICE_AUDIENCE);
    }

    public JwtDecoder userDecoder() {
        var decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) keys.getPublic()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(ISSUER),
            new AccessTokenValidator(USER_AUDIENCE)));
        return decoder;
    }

    /** Client credentials token as Keycloak issues it for a confidential client. */
    String serviceToken(String clientId, String audience, String scope) {
        return sign(keys, builder -> builder.subject("service-account-" + clientId).claim("azp", clientId)
            .audience(List.of(audience)).claim("scope", scope).claim("typ", "Bearer"));
    }

    /** User access token of the public client ({@code aud=sanigest-api}). */
    public String userToken(String subject) {
        return sign(keys, builder -> builder.subject(subject).claim("azp", "sanigest-local")
            .audience(List.of(USER_AUDIENCE))
            .claim("scope", "openid email profile").claim("typ", "Bearer"));
    }

    public String sign(KeyPair keyPair, UnaryOperator<JwtClaimsSet.Builder> claims) {
        var signingKey = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
            .privateKey((RSAPrivateKey) keyPair.getPrivate())
            .keyID("k").build();
        var builder = JwtClaimsSet.builder().issuer(ISSUER).issuedAt(Instant.now().minusSeconds(5))
            .expiresAt(Instant.now().plusSeconds(300));
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)))
            .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.apply(builder).build()))
            .getTokenValue();
    }

    static ServiceAuthenticationProperties userServiceMatrix() {
        return new ServiceAuthenticationProperties(USER_SERVICE_AUDIENCE, USER_SCOPE, List.of(
            new ServiceAuthenticationProperties.Caller(GATEWAY, List.of("sanigest.user.v1.UserService/BootstrapUser",
                "sanigest.user.v1.UserService/GetCurrentUser")),
            new ServiceAuthenticationProperties.Caller(COMPANY, List.of("sanigest.user.v1.UserService/GetCurrentUser"))));
    }

    private static KeyPair generate() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
