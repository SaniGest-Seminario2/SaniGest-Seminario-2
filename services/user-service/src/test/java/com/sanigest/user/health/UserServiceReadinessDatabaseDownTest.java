package com.sanigest.user.health;

import static com.sanigest.user.health.UserServiceHealthEndpointsTest.get;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.user.config.PostgreSqlTestConfig;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Con PostgreSQL detenido la readiness pasa a DOWN (503) y la liveness sigue UP: Docker deja de considerar
 * disponible el servicio sin que una caída temporal de la base de datos provoque reinicios.
 * El contenedor se detiene durante la prueba: contexto propio y descartado al terminar.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    UserServiceHealthEndpointsTest.GRPC_PORT,
    UserServiceHealthEndpointsTest.ISSUER_URI,
    UserServiceHealthEndpointsTest.JWK_SET_URI,
    "management.endpoints.web.exposure.include=health,info",
    "management.endpoint.health.probes.enabled=true",
    "management.endpoint.health.group.readiness.include=readinessState,db",
    "management.endpoint.health.show-details=never",
    "management.endpoint.health.show-components=never",
    // Sin esperar los 30 s por defecto de Hikari al comprobar una base de datos caída.
    "spring.datasource.hikari.connection-timeout=2000"
})
@Import(PostgreSqlTestConfig.class)
@DirtiesContext
class UserServiceReadinessDatabaseDownTest {

    @LocalServerPort private int port;
    @Autowired private PostgreSQLContainer postgres;

    @Test
    void readinessFollowsDatabaseWhileLivenessIgnoresIt() throws Exception {
        assertEquals(200, get(port, "/actuator/health/readiness").statusCode(), "UP con PostgreSQL disponible");

        postgres.stop();

        var readiness = get(port, "/actuator/health/readiness");
        assertEquals(503, readiness.statusCode(), readiness.body());
        assertTrue(readiness.body().contains("\"status\":\"DOWN\""), readiness.body());
        String body = readiness.body().toLowerCase();
        assertFalse(body.contains("jdbc") || body.contains("exception") || body.contains("postgres"),
            "sin detalles del fallo: " + readiness.body());

        var liveness = get(port, "/actuator/health/liveness");
        assertEquals(200, liveness.statusCode(), liveness.body());
        assertTrue(liveness.body().contains("\"status\":\"UP\""), liveness.body());
    }
}
