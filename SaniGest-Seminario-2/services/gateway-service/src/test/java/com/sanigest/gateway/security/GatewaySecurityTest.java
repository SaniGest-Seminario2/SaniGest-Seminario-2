package com.sanigest.gateway.security;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.sanigest.gateway.config.properties.GatewayCorsProperties;
import com.sanigest.security.jwt.JwtValidationConfig;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The gateway's effective policy over the full application: mandatory JWT (with the same rules as the services),
 * public health only through GET, no session and CORS limited to the frontend. The gRPC targets point to a
 * closed port: an authenticated request gets through security and fails later (503), never with 401.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "user.grpc.target=127.0.0.1:1", "user.grpc.timeout=2s",
    "company.grpc.target=127.0.0.1:1", "company.grpc.timeout=2s",
    "gateway.cors.allowed-origins=http://localhost:3000"
})
class GatewaySecurityTest {

    static final String ISSUER = "https://issuer.test/realms/sanigest";
    static final KeyPair KEYS = keyPair();
    static final KeyPair FOREIGN = keyPair();

    @LocalServerPort int port;
    WebTestClient webClient;

    @BeforeEach
    void client() {
        webClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
            .responseTimeout(java.time.Duration.ofSeconds(15)).build();
    }

    @TestConfiguration
    static class Decoder {
        @Bean
        ReactiveJwtDecoder reactiveJwtDecoder() {
            var decoder = NimbusReactiveJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidationConfig.accessTokenValidator(ISSUER, "sanigest-api"));
            return decoder;
        }
    }

    @Test
    void protectedRouteWithoutTokenIs401WithApiResponse() {
        webClient.get().uri("/users/me").exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().valueMatches(HttpHeaders.WWW_AUTHENTICATE, "Bearer.*")
            .expectBody().jsonPath("$.success").isEqualTo(false)
            .jsonPath("$.message").isEqualTo("Authentication required");
    }

    @Test
    void tokensRejectedByGatewayNeverReachTheServices() {
        Instant expiresAt = Instant.now().plusSeconds(300);
        assertUnauthorized("no-es-un-jwt");
        assertUnauthorized(token(FOREIGN, builder -> {}));
        assertUnauthorized(token(KEYS, builder -> builder.issuer("https://otro.test")));
        assertUnauthorized(token(KEYS, builder -> builder.expiresAt(Instant.now().minusSeconds(600))
            .issuedAt(Instant.now().minusSeconds(1200))));
        assertUnauthorized(token(KEYS,
            builder -> builder.audience(List.of("account")).claim("azp", "sanigest-postman")));
        assertUnauthorized(token(KEYS, builder -> builder.claim("typ", "ID")));
        assertUnauthorized(token(KEYS, builder -> builder.claim("typ", "Refresh")));
        assertUnauthorized(token(KEYS, builder -> builder.claims(claims -> claims.remove("sub")).expiresAt(expiresAt)));
    }

    @Test
    void validTokenPassesTheGatewayAndIsForwarded() {
        // 503: the gateway accepted the token and called the service (unreachable in this test).
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEYS, builder -> {}))
            .exchange().expectStatus().isEqualTo(503)
            .expectHeader().doesNotExist(HttpHeaders.SET_COOKIE);
    }

    @Test
    void healthIsPublicOnlyForGet() {
        webClient.get().uri("/actuator/health").exchange().expectStatus().isOk();
        webClient.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        webClient.post().uri("/actuator/health").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/actuator/info").exchange().expectStatus().isUnauthorized();
        webClient.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void administrativeEndpointsAreNotExposedEvenWithAValidToken() {
        String token = token(KEYS, builder -> {});
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/gateway/routes",
                "/actuator/health/livenessState", "/company-service/actuator/env")) {
            webClient.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange().expectStatus().isNotFound();
        }
    }

    @Test
    void corsAllowsOnlyTheConfiguredFrontendOrigin() {
        webClient.options().uri("/users/me")
            .header(HttpHeaders.ORIGIN, "http://localhost:3000")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
            .exchange().expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
            .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
        webClient.options().uri("/users/me")
            .header(HttpHeaders.ORIGIN, "https://evil.example")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .exchange().expectStatus().isForbidden();
    }

    @Test
    void corsPropertiesRejectWildcards() {
        assertThrows(IllegalArgumentException.class,
            () -> new GatewayCorsProperties(List.of("*"), java.time.Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class,
            () -> new GatewayCorsProperties(List.of("http://localhost:3000/"), java.time.Duration.ofMinutes(1)));
    }

    private void assertUnauthorized(String token) {
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .exchange().expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.success").isEqualTo(false);
    }

    static String token(KeyPair keys, Consumer<JwtClaimsSet.Builder> custom) {
        var signingKey = new RSAKey.Builder((RSAPublicKey) keys.getPublic())
            .privateKey((RSAPrivateKey) keys.getPrivate())
            .keyID("k").build();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject("kc-subject-1").audience(List.of("sanigest-api"))
            .claim("typ", "Bearer").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        custom.accept(claims);
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)))
            .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build()))
            .getTokenValue();
    }

    static KeyPair keyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
