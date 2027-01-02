package com.sanigest.company.health;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.service.InvitationOutboxTestSupport;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Full startup of Company Service with a real PostgreSQL and the shared HTTP policy of libraries/security.
 * Kafka, Keycloak and User Service are NOT available (unreachable addresses): readiness is still UP because the
 * Transactional Outbox allows accepting operations and publishing later.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "company.grpc.port=0",
    "user.grpc.target=127.0.0.1:1",
    "sanigest.outbox.enabled=true",
    "sanigest.outbox.kafka.bootstrap-servers=127.0.0.1:1",
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs",
    InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
    InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY,
    // Same as config-data/company-service.yml (Config Server is not used in the tests).
    "management.endpoints.web.exposure.include=health",
    "management.endpoint.health.probes.enabled=true",
    "management.endpoint.health.group.readiness.include=readinessState,db",
    "management.endpoint.health.show-details=never",
    "management.endpoint.health.show-components=never",
    // Redis is only a cache (fail-open): it does not take part in health.
    "management.health.redis.enabled=false"
})
// The container is class-level (static @Container): Testcontainers stops it when the class ends. Without
// @DirtiesContext the context stayed in the cache and was closed in the JVM's shutdown hook; with the create-drop of then,
// Hibernate tried to drop the schema against an already stopped PostgreSQL and Hikari waited for its connectionTimeout
// (30 s), so Surefire killed the fork (BUG-TEST-004). Closing the context at the end of the class does it with the
// database still alive.
@DirtiesContext
class CompanyServiceHealthEndpointsTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17");

    private static final String ACTUATOR_MEDIA_TYPE = "application/vnd.spring-boot.actuator";
    private static final List<String> HEALTH_PATHS =
        List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness");

    @LocalServerPort private int port;

    @Test
    void healthEndpointsAreUpWithoutJwtEvenWithKafkaUnavailable() throws Exception {
        for (String path : HEALTH_PATHS) {
            var response = get(path);
            assertEquals(200, response.statusCode(), path);
            assertTrue(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path + " -> " + contentType(response));
            assertTrue(response.body().contains("\"status\":\"UP\""), path + " -> " + response.body());
        }
    }

    @Test
    void healthResponsesDoNotRevealInternalDetails() throws Exception {
        for (String path : HEALTH_PATHS) {
            String body = get(path).body().toLowerCase();
            for (String forbidden : new String[] {"components", "details", "jdbc", "postgres", "kafka", "password",
                                                  "token", "key"}) {
                assertFalse(body.contains(forbidden), path + " exposes '" + forbidden + "': " + body);
            }
        }
    }

    @Test
    void otherActuatorEndpointsAndMethodsRequireJwt() throws Exception {
        for (String path : List.of("/actuator", "/actuator/info", "/actuator/env", "/actuator/beans",
                                   "/actuator/configprops", "/actuator/heapdump", "/actuator/threaddump",
                                   "/actuator/loggers", "/actuator/mappings", "/actuator/metrics",
                                   "/actuator/health/db")) {
            assertEquals(401, get(path).statusCode(), path);
        }
        for (String path : HEALTH_PATHS) {
            var post = send(HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.noBody()).build());
            assertEquals(401, post.statusCode(), "POST " + path);
        }
    }

    @Test
    void businessPathsStillRequireValidJwt() throws Exception {
        var anonymous = get("/companies");
        assertEquals(401, anonymous.statusCode());
        assertTrue(anonymous.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));

        var malformed = send(HttpRequest.newBuilder(uri("/companies"))
            .header("Authorization", "Bearer no-es-un-jwt").POST(HttpRequest.BodyPublishers.noBody()).build());
        assertEquals(401, malformed.statusCode());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static String contentType(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElse("");
    }
}
