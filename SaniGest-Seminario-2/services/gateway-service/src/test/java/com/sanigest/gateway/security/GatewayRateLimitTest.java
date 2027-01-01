package com.sanigest.gateway.security;

import static com.sanigest.gateway.security.GatewaySecurityTest.KEYS;
import static com.sanigest.gateway.security.GatewaySecurityTest.token;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;

import com.sanigest.security.jwt.JwtValidationConfig;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The filter is registered behind the security chain and counts in a real Redis. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "user.grpc.target=127.0.0.1:1", "user.grpc.timeout=2s",
    "company.grpc.target=127.0.0.1:1", "company.grpc.timeout=2s",
    "gateway.cors.allowed-origins=http://localhost:3000",
    "gateway.rate-limit.enabled=true", "gateway.rate-limit.requests=2", "gateway.rate-limit.writes=2",
    "gateway.rate-limit.window=1h", "gateway.rate-limit.timeout=2s"
})
class GatewayRateLimitTest {

    @SuppressWarnings("resource") // Testcontainers closes the container when the class finishes.
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.url", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    }

    @LocalServerPort int port;
    WebTestClient webClient;

    @BeforeEach
    void client() {
        webClient = WebTestClient.bindToServer().baseUrl("http://localhost:" + port)
            .responseTimeout(Duration.ofSeconds(15)).build();
    }

    @TestConfiguration
    static class Decoder {
        @Bean
        ReactiveJwtDecoder reactiveJwtDecoder() {
            var decoder = NimbusReactiveJwtDecoder.withPublicKey((RSAPublicKey) KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidationConfig.accessTokenValidator(GatewaySecurityTest.ISSUER, "sanigest-api"));
            return decoder;
        }
    }

    @Test
    void aboveTheUserQuotaAnswers429AndAnonymousRequestsDoNotCount() {
        String bearer = "Bearer " + token(KEYS, builder -> builder.subject("rate-limit-user"));
        for (int i = 0; i < 3; i++) {
            webClient.get().uri("/users/me").exchange().expectStatus().isUnauthorized();
            webClient.get().uri("/actuator/health").exchange().expectStatus().isOk();
        }
        // 503: the token passed and the gateway called the service (unreachable in this test).
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, bearer).exchange().expectStatus()
            .isEqualTo(503);
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, bearer).exchange().expectStatus()
            .isEqualTo(503);
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, bearer).exchange()
            .expectStatus().isEqualTo(429)
            .expectHeader().exists(HttpHeaders.RETRY_AFTER)
            .expectBody().jsonPath("$.success").isEqualTo(false);

        String other = "Bearer " + token(KEYS, builder -> builder.subject("otro-usuario"));
        webClient.get().uri("/users/me").header(HttpHeaders.AUTHORIZATION, other).exchange().expectStatus()
            .isEqualTo(503);
    }
}
