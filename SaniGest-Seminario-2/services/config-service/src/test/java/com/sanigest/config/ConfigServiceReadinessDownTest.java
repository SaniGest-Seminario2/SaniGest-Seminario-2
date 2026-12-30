package com.sanigest.config;

import static com.sanigest.config.ConfigServiceHealthTest.get;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * configServer indicator: without a readable configuration for the clients (config-data empty or badly
 * mounted) readiness is DOWN (503) and liveness is still UP, so as not to cause restarts because of a data
 * problem.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConfigServiceReadinessDownTest {

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void emptyConfigData(DynamicPropertyRegistry registry) throws Exception {
        Path empty = Files.createTempDirectory("sanigest-empty-config-data");
        empty.toFile().deleteOnExit();
        registry.add("spring.cloud.config.server.native.search-locations", () -> empty.toUri().toString());
    }

    @Test
    void readinessIsDownWhileLivenessStaysUp() throws Exception {
        var readiness = get(port, "/actuator/health/readiness");
        assertEquals(503, readiness.statusCode(), readiness.body());
        assertTrue(readiness.body().contains("\"status\":\"DOWN\""), readiness.body());
        assertFalse(readiness.body().contains("components"), readiness.body());
        assertFalse(readiness.body().contains("exception"), "sin detalles del error: " + readiness.body());

        var liveness = get(port, "/actuator/health/liveness");
        assertEquals(200, liveness.statusCode());
        assertTrue(liveness.body().contains("\"status\":\"UP\""), liveness.body());

        var health = get(port, "/actuator/health");
        assertEquals(503, health.statusCode(), "la salud agregada también refleja el fallo");
    }
}
