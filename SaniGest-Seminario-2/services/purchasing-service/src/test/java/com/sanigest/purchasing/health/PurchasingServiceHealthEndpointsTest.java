package com.sanigest.purchasing.health;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.purchasing.config.PostgreSqlTestConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Arranque completo de Purchasing Service con PostgreSQL real (Testcontainers) y la política HTTP compartida de
 * libraries/security. Keycloak no está disponible (JWKS inaccesible): la salud no depende de él.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    PurchasingServiceHealthEndpointsTest.GRPC_PORT,
    PurchasingServiceHealthEndpointsTest.ISSUER_URI,
    PurchasingServiceHealthEndpointsTest.JWK_SET_URI,
    // Igual que config-data/purchasing-service.yml (el Config Server no se usa en las pruebas).
    "management.endpoints.web.exposure.include=health",
    "management.endpoint.health.probes.enabled=true",
    "management.endpoint.health.group.readiness.include=readinessState,db",
    "management.endpoint.health.show-details=never",
    "management.endpoint.health.show-components=never",
    // Redis es solo caché (fail-open): no participa en el health.
    "management.health.redis.enabled=false"
})
@Import(PostgreSqlTestConfig.class)
class PurchasingServiceHealthEndpointsTest {

    static final String GRPC_PORT = "purchasing.grpc.port=0";
    static final String ISSUER_URI = "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest";
    static final String JWK_SET_URI =
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs";
    static final String ACTUATOR_MEDIA_TYPE = "application/vnd.spring-boot.actuator";
    static final List<String> HEALTH_PATHS =
        List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness");

    @LocalServerPort private int port;

    @Test
    void healthEndpointsAreUpWithoutJwt() throws Exception {
        for (String path : HEALTH_PATHS) {
            var response = get(port, path);
            assertEquals(200, response.statusCode(), path);
            assertTrue(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path + " -> " + contentType(response));
            assertTrue(response.body().contains("\"status\":\"UP\""), path + " -> " + response.body());
        }
    }

    @Test
    void healthResponsesDoNotRevealInternalDetails() throws Exception {
        for (String path : HEALTH_PATHS) {
            String body = get(port, path).body().toLowerCase();
            for (String forbidden : new String[] {"components", "details", "jdbc", "postgres", "password", "token"}) {
                assertFalse(body.contains(forbidden), path + " expone '" + forbidden + "': " + body);
            }
        }
    }

    @Test
    void otherActuatorEndpointsAndMethodsRequireJwt() throws Exception {
        for (String path : List.of("/actuator", "/actuator/info", "/actuator/env", "/actuator/beans",
                                   "/actuator/configprops", "/actuator/heapdump", "/actuator/threaddump",
                                   "/actuator/loggers", "/actuator/mappings", "/actuator/health/db")) {
            assertEquals(401, get(port, path).statusCode(), path);
        }
        for (String path : HEALTH_PATHS) {
            var post = send(HttpRequest.newBuilder(uri(port, path)).POST(HttpRequest.BodyPublishers.noBody()).build());
            assertEquals(401, post.statusCode(), "POST " + path);
        }
    }

    @Test
    void businessPathsStillRequireValidJwt() throws Exception {
        var anonymous = get(port, "/suppliers");
        assertEquals(401, anonymous.statusCode());
        assertTrue(anonymous.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));

        var malformed = send(HttpRequest.newBuilder(uri(port, "/suppliers"))
            .header("Authorization", "Bearer no-es-un-jwt").GET().build());
        assertEquals(401, malformed.statusCode());
    }

    static HttpResponse<String> get(int port, String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(port, path)).GET().build());
    }

    static HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    static URI uri(int port, String path) {
        return URI.create("http://localhost:" + port + path);
    }

    static String contentType(HttpResponse<?> response) {
        return response.headers().firstValue("Content-Type").orElse("");
    }
}
