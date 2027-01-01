package com.sanigest.config;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Health of Config Service with the repository's real config-data/: Actuator answers /actuator/health* (not the
 * /{application}/{profile} controller) and the clients' configurations are still served with safe monitoring
 * blocks. The failure case (readiness DOWN) is in {@link ConfigServiceReadinessDownTest}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConfigServiceHealthTest {

    static final String ACTUATOR_MEDIA_TYPE = "application/vnd.spring-boot.actuator";
    private static final List<String> CLIENTS =
        List.of("gateway-service", "user-service", "company-service", "notification-service");

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void configData(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.config.server.native.search-locations",
            () -> repositoryConfigData().toUri().toString());
    }

    @Test
    void healthIsServedByActuatorAndNotByConfigServer() throws Exception {
        var response = get(port, "/actuator/health");
        assertEquals(200, response.statusCode());
        assertTrue(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), contentType(response));
        assertTrue(response.body().contains("\"status\":\"UP\""), response.body());
        // Signature of the earlier false positive: a Spring Cloud Config Environment for the "actuator" app.
        assertFalse(response.body().contains("propertySources"), response.body());
        assertFalse(response.body().contains("\"name\":\"actuator\""), response.body());
        assertFalse(response.body().contains("components"), "show-components=never");
    }

    @Test
    void livenessAndReadinessAreUp() throws Exception {
        for (String path : List.of("/actuator/health/liveness", "/actuator/health/readiness")) {
            var response = get(port, path);
            assertEquals(200, response.statusCode(), path);
            assertTrue(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path);
            assertTrue(response.body().contains("\"status\":\"UP\""), path + " -> " + response.body());
            assertFalse(response.body().contains("components"), path);
        }
    }

    @Test
    void postOnHealthIsNotAccepted() throws Exception {
        var response = send(HttpRequest.newBuilder(uri(port, "/actuator/health"))
            .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertTrue(response.statusCode() >= 400, "POST /actuator/health -> " + response.statusCode());
    }

    @Test
    void administrativeActuatorEndpointsAreNotExposed() throws Exception {
        // Config Server does not use Spring Security (internal network, port published only on 127.0.0.1): the
        // protection is not exposing them. A two-segment unexposed route may resolve as /{application}/{profile}
        // (empty configuration of a nonexistent "actuator" application), but Actuator never answers it.
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/heapdump",
                                   "/actuator/threaddump", "/actuator/loggers", "/actuator/mappings",
                                   "/actuator/info")) {
            var response = get(port, path);
            assertFalse(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path + " served by Actuator");
            // Signatures of Actuator's real responses (env, beans/configprops/mappings, threaddump). The endpoint's id
            // is not searched for: Config Server returns it as a profile ("profiles":["beans"]) in its empty
            // Environment.
            assertFalse(response.body().contains("activeProfiles"), path + " -> " + response.body());
            assertFalse(response.body().contains("\"contexts\""), path + " -> " + response.body());
            assertFalse(response.body().contains("\"threads\""), path + " -> " + response.body());
        }
        var shutdown = send(HttpRequest.newBuilder(uri(port, "/actuator/shutdown"))
            .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertTrue(shutdown.statusCode() >= 400, "POST /actuator/shutdown -> " + shutdown.statusCode());
    }

    @Test
    void stillServesClientConfigurationWithSafeMonitoringSettings() throws Exception {
        var probes = Pattern.compile("\"management\\.endpoint\\.health\\.probes\\.enabled\":\"?true\"?");
        var details = Pattern.compile("\"management\\.endpoint\\.health\\.show-details\":\"never\"");
        var exposure = Pattern.compile("\"management\\.endpoints\\.web\\.exposure\\.include\":\"([^\"]*)\"");
        for (String client : CLIENTS) {
            var response = get(port, "/" + client + "/default");
            assertEquals(200, response.statusCode(), client);
            String body = response.body();
            assertTrue(body.contains(client + ".yml"), client + ": missing the source -> " + body);
            assertTrue(probes.matcher(body).find(), client + ": probes disabled");
            assertTrue(details.matcher(body).find(), client + ": show-details other than never");

            var matcher = exposure.matcher(body);
            assertTrue(matcher.find(), client + ": without management.endpoints.web.exposure.include");
            for (String endpoint : matcher.group(1).split(",")) {
                assertTrue(Set.of("health", "info").contains(endpoint.trim()), client + " exposes '" + endpoint + "'");
            }
        }
    }

    @Test
    void readinessGroupsOnlyIncludeTheirCriticalDependencies() throws Exception {
        // Kafka, Keycloak, Config Server, SMTP and other microservices are not part of any readiness.
        var include = Pattern.compile("\"management\\.endpoint\\.health\\.group\\.readiness\\.include\":\"([^\"]*)\"");
        var expected = Map.of(
            "gateway-service", Set.of("readinessState"),
            "user-service", Set.of("readinessState", "db"),
            "company-service", Set.of("readinessState", "db"),
            "notification-service", Set.of("readinessState", "db", "invitationDecryption"));
        for (String client : CLIENTS) {
            var matcher = include.matcher(get(port, "/" + client + "/default").body());
            assertTrue(matcher.find(), client + ": without an explicit readiness group");
            assertEquals(expected.get(client), Set.of(matcher.group(1).split(",")), client);
        }
    }

    /** Looks for the repository's config-data/ going up from the working directory (Maven or IDE). */
    static Path repositoryConfigData() {
        for (Path directory = Path.of("").toAbsolutePath(); directory != null; directory = directory.getParent()) {
            Path candidate = directory.resolve("config-data");
            if (Files.isRegularFile(candidate.resolve("user-service.yml"))) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("config-data/ not found from " + Path.of("").toAbsolutePath());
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
