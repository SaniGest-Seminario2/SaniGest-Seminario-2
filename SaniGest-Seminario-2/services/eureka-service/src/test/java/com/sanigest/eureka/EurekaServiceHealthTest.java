package com.sanigest.eureka;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Endpoints de salud de Eureka con la configuración real de src/main/resources/application.yml. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EurekaServiceHealthTest {

    private static final String ACTUATOR_MEDIA_TYPE = "application/vnd.spring-boot.actuator";

    @LocalServerPort private int port;

    @Test
    void healthLivenessAndReadinessAreUp() throws Exception {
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
    void administrativeActuatorEndpointsAreNotExposed() throws Exception {
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/heapdump",
                                   "/actuator/threaddump", "/actuator/loggers", "/actuator/mappings",
                                   "/actuator/info")) {
            var response = get(path);
            assertNotEquals(200, response.statusCode(), path);
            assertFalse(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path);
        }
        // show-components=never: los componentes individuales no se pueden consultar.
        assertEquals(404, get("/actuator/health/livenessState").statusCode());
        var post = send(HttpRequest.newBuilder(uri("/actuator/health")).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertTrue(post.statusCode() >= 400, "POST /actuator/health -> " + post.statusCode());
        var shutdown = send(HttpRequest.newBuilder(uri("/actuator/shutdown")).POST(HttpRequest.BodyPublishers.noBody()).build());
        assertTrue(shutdown.statusCode() >= 400, "POST /actuator/shutdown -> " + shutdown.statusCode());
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
