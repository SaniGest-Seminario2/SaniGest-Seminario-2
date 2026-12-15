package com.sanigest.gateway.security;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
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
 * Política efectiva del gateway sobre la aplicación completa: JWT obligatorio (con las mismas reglas que los
 * servicios), salud pública solo por GET, sin sesión y CORS limitado al frontend. Los destinos gRPC apuntan a un
 * puerto cerrado: una petición autenticada atraviesa la seguridad y falla después (503), nunca con 401.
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
    WebTestClient web;

    @BeforeEach
    void client() {
        web = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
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
        web.get().uri("/users/me").exchange()
            .expectStatus().isUnauthorized()
            .expectHeader().valueMatches(HttpHeaders.WWW_AUTHENTICATE, "Bearer.*")
            .expectBody().jsonPath("$.success").isEqualTo(false)
            .jsonPath("$.message").isEqualTo("Se requiere autenticación");
    }

    @Test
    void tokensRejectedByGatewayNeverReachTheServices() {
        Instant exp = Instant.now().plusSeconds(300);
        assertUnauthorized("no-es-un-jwt");
        assertUnauthorized(token(FOREIGN, b -> {}));
        assertUnauthorized(token(KEYS, b -> b.issuer("https://otro.test")));
        assertUnauthorized(token(KEYS, b -> b.expiresAt(Instant.now().minusSeconds(600))
            .issuedAt(Instant.now().minusSeconds(1200))));
        assertUnauthorized(token(KEYS, b -> b.audience(List.of("account")).claim("azp", "sanigest-postman")));
        assertUnauthorized(token(KEYS, b -> b.claim("typ", "ID")));
        assertUnauthorized(token(KEYS, b -> b.claim("typ", "Refresh")));
        assertUnauthorized(token(KEYS, b -> b.claims(c -> c.remove("sub")).expiresAt(exp)));
    }

    @Test
    void validTokenPassesTheGatewayAndIsForwarded() {
        // 503: el gateway aceptó el token y llamó al servicio (inalcanzable en esta prueba).
        web.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token(KEYS, b -> {}))
            .exchange().expectStatus().isEqualTo(503)
            .expectHeader().doesNotExist(HttpHeaders.SET_COOKIE);
    }

    @Test
    void healthIsPublicOnlyForGet() {
        web.get().uri("/actuator/health").exchange().expectStatus().isOk();
        web.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        web.post().uri("/actuator/health").exchange().expectStatus().isUnauthorized();
        web.get().uri("/actuator/info").exchange().expectStatus().isUnauthorized();
        web.get().uri("/actuator/env").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void administrativeEndpointsAreNotExposedEvenWithAValidToken() {
        String token = token(KEYS, b -> {});
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/gateway/routes",
                "/actuator/health/livenessState", "/company-service/actuator/env")) {
            web.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange().expectStatus().isNotFound();
        }
    }

    @Test
    void corsAllowsOnlyTheConfiguredFrontendOrigin() {
        web.options().uri("/users/me")
            .header(HttpHeaders.ORIGIN, "http://localhost:3000")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization")
            .exchange().expectStatus().isOk()
            .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000")
            .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS);
        web.options().uri("/users/me")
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
        web.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .exchange().expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.success").isEqualTo(false);
    }

    static String token(KeyPair keys, Consumer<JwtClaimsSet.Builder> custom) {
        var jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic()).privateKey((RSAPrivateKey) keys.getPrivate())
            .keyID("k").build();
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject("kc-subject-1").audience(List.of("sanigest-api"))
            .claim("typ", "Bearer").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300));
        custom.accept(claims);
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)))
            .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims.build()))
            .getTokenValue();
    }

    static KeyPair keyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
