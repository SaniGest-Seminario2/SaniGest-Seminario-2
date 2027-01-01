package com.sanigest.company.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.CompanyServiceApplication;
import com.sanigest.company.service.InvitationOutboxTestSupport;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts the service against a new database, one from before Flyway and one whose schema does not match. */
@Testcontainers
class SchemaMigrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
        .withUsername("test").withPassword("test");

    @BeforeEach
    void emptyDatabases() throws Exception {
        for (String name : List.of("fresh", "existing")) {
            execute("postgres", "DROP DATABASE IF EXISTS " + name + " WITH (FORCE)");
            execute("postgres", "CREATE DATABASE " + name);
        }
    }

    @Test
    void upgradesAnExistingDatabaseToTheSameSchemaAsANewOneWithoutLosingRows() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        var before = rows("existing");
        assertEquals(16, before.size());

        startService("fresh");
        startService("existing");

        assertEquals(schema("fresh"), schema("existing"));
        assertEquals(before, rows("existing"));
        // Second startup: nothing pending and nothing changes.
        startService("existing");
        assertEquals(before, rows("existing"));
    }

    @Test
    void doesNotStartIfTheSchemaDoesNotMatchTheEntities() throws Exception {
        startService("fresh");
        execute("fresh", "ALTER TABLE companies DROP COLUMN province");

        var failure = assertThrows(Exception.class, () -> startService("fresh"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("missing column [province] in table [companies]"), cause.getMessage());
    }

    private static void startService(String database) {
        new SpringApplicationBuilder(CompanyServiceApplication.class).web(WebApplicationType.SERVLET).run(
            "--server.port=0",
            "--spring.datasource.url=" + url(database),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
            "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/certs",
            "--company.grpc.port=0",
            "--user.grpc.target=127.0.0.1:1",
            "--" + InvitationOutboxTestSupport.TEST_KEY_PROPERTY,
            "--" + InvitationOutboxTestSupport.TEST_KEY_ID_PROPERTY
        ).close();
    }

    /** Tables, constraints and indexes as PostgreSQL describes them, without Flyway's own table. */
    private static String schema(String database) throws Exception {
        var dump = POSTGRES.execInContainer("pg_dump", "--schema-only", "--no-owner", "-T", "flyway_schema_history",
            "-U", POSTGRES.getUsername(), database);
        assertEquals(0, dump.getExitCode(), dump.getStderr());
        assertTrue(dump.getStdout().contains("CREATE TABLE public.companies"));
        // The restrict and unrestrict lines carry a random token on each dump.
        return dump.getStdout().lines().filter(line -> !line.startsWith("\\")).collect(Collectors.joining("\n"));
    }

    /**
     * Without the columns V2, V3 and V4 add, but only with their expected value: another one would show up as a difference.
     * Without the outbox version either, which V5 drops.
     */
    private static List<String> rows(String database) {
        var source = new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(source);
        var rows = new ArrayList<String>();
        for (String table : jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'"
                + " AND tablename <> 'flyway_schema_history' ORDER BY tablename", String.class)) {
            rows.addAll(jdbc.queryForList("SELECT '" + table + " ' || to_jsonb(t)::text FROM " + table + " t ORDER BY 1",
                String.class));
        }
        return rows.stream().map(row -> row.startsWith("outbox_events ") ? row.replaceFirst("\"version\": \\d+, ", "") : row)
            .map(row -> row.replace("\"allow_negative_stock\": false, ", "")
            .replace("\"country\": \"DO\", ", "").replace("\"expiry_alert_days\": \"30,15,7\", ", "")).toList();
    }

    private static void execute(String database, String sql) throws Exception {
        try (var connection = DriverManager.getConnection(url(database), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static String url(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }
}
