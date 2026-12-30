package com.sanigest.gateway;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Health of the gateway (configuration of src/test/resources/application.yml, a copy of
 * config-data/gateway-service.yml).
 * Readiness does not depend on User/Company Service: in this test neither is available and it is still UP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayHealthEndpointsTest {

    private static final String ACTUATOR_MEDIA_TYPE = "application/vnd.spring-boot.actuator";

    @LocalServerPort private int port;

    @Test
    void healthLivenessAndReadinessAreUpWithoutBackends() throws Exception {
        for (String path : List.of("/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness")) {
            var response = get(path);
            assertEquals(200, response.statusCode(), path);
            assertTrue(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path + " -> " + contentType(response));
            assertTrue(response.body().contains("\"status\":\"UP\""), path + " -> " + response.body());
            assertFalse(response.body().contains("components"), path + ": show-components=never");
            assertFalse(response.body().contains("details"), path + ": show-details=never");
        }
    }

    @Test
    void administrativeEndpointsAreNotExposedNorRoutedToOtherServices() throws Exception {
        // It includes Spring Cloud Gateway's "gateway" endpoint (routes and filters) and routes that a proxy could forward.
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/heapdump",
                                   "/actuator/threaddump", "/actuator/loggers", "/actuator/mappings",
                                   "/actuator/gateway", "/actuator/gateway/routes",
                                   "/company-service/actuator/env", "/user-service/actuator/health")) {
            // Without a token, the gateway's security answers 401 before resolving the route: it does not even
            // reveal whether it exists. With a token they are still not exposed (404; see GatewaySecurityTest).
            var response = get(path);
            assertEquals(401, response.statusCode(), path);
            assertFalse(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path);
        }
        // show-components=never and outside the public routes: the individual components cannot be queried.
        assertEquals(401, get("/actuator/health/livenessState").statusCode());
        var post = send(HttpRequest.newBuilder(uri("/actuator/health")).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertTrue(post.statusCode() >= 400, "POST /actuator/health -> " + post.statusCode());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)).GET().build());
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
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
