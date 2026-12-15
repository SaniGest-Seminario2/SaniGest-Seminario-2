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
 * Salud de Config Service con el config-data/ real del repositorio: /actuator/health* lo atiende Actuator (no el
 * controlador /{application}/{profile}) y se siguen sirviendo las configuraciones de los clientes con bloques de
 * monitorización seguros. El caso de fallo (readiness DOWN) está en {@link ConfigServiceReadinessDownTest}.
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
        // Firma del falso positivo anterior: un Environment de Spring Cloud Config para la app "actuator".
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
        // Config Server no usa Spring Security (red interna, puerto publicado solo en 127.0.0.1): la protección es
        // no exponerlos. Una ruta no expuesta de dos segmentos puede resolverse como /{application}/{profile}
        // (configuración vacía de una aplicación "actuator" inexistente), pero nunca la atiende Actuator.
        for (String path : List.of("/actuator/env", "/actuator/beans", "/actuator/configprops", "/actuator/heapdump",
                                   "/actuator/threaddump", "/actuator/loggers", "/actuator/mappings",
                                   "/actuator/info")) {
            var response = get(port, path);
            assertFalse(contentType(response).startsWith(ACTUATOR_MEDIA_TYPE), path + " servido por Actuator");
            // Firmas de las respuestas reales de Actuator (env, beans/configprops/mappings, threaddump). No se busca el
            // id del endpoint: Config Server lo devuelve como perfil ("profiles":["beans"]) en su Environment vacío.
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
            assertTrue(body.contains(client + ".yml"), client + ": falta la fuente -> " + body);
            assertTrue(probes.matcher(body).find(), client + ": probes deshabilitadas");
            assertTrue(details.matcher(body).find(), client + ": show-details distinto de never");

            var matcher = exposure.matcher(body);
            assertTrue(matcher.find(), client + ": sin management.endpoints.web.exposure.include");
            for (String endpoint : matcher.group(1).split(",")) {
                assertTrue(Set.of("health", "info").contains(endpoint.trim()), client + " expone '" + endpoint + "'");
            }
        }
    }

    @Test
    void readinessGroupsOnlyIncludeTheirCriticalDependencies() throws Exception {
        // Kafka, Keycloak, Eureka, Config Server, SMTP y otros microservicios no forman parte de ninguna readiness.
        var include = Pattern.compile("\"management\\.endpoint\\.health\\.group\\.readiness\\.include\":\"([^\"]*)\"");
        var expected = Map.of(
            "gateway-service", Set.of("readinessState"),
            "user-service", Set.of("readinessState", "db"),
            "company-service", Set.of("readinessState", "db"),
            "notification-service", Set.of("readinessState", "db", "invitationDecryption"));
        for (String client : CLIENTS) {
            var matcher = include.matcher(get(port, "/" + client + "/default").body());
            assertTrue(matcher.find(), client + ": sin grupo readiness explícito");
            assertEquals(expected.get(client), Set.of(matcher.group(1).split(",")), client);
        }
    }

    /** Busca config-data/ del repositorio subiendo desde el directorio de trabajo (Maven o IDE). */
    static Path repositoryConfigData() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path candidate = dir.resolve("config-data");
            if (Files.isRegularFile(candidate.resolve("user-service.yml"))) {
                return candidate.normalize();
            }
        }
        throw new IllegalStateException("No se encontró config-data/ desde " + Path.of("").toAbsolutePath());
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
