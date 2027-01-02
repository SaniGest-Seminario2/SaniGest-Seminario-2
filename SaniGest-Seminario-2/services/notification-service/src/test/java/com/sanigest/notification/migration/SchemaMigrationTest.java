package com.sanigest.notification.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.NotificationServiceApplication;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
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
        assertEquals(5, before.size());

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
        execute("fresh", "ALTER TABLE notifications DROP COLUMN claim_id");

        var failure = assertThrows(Exception.class, () -> startService("fresh"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("missing column [claim_id] in table [notifications]"), cause.getMessage());
    }

    private static void startService(String database) {
        new SpringApplicationBuilder(NotificationServiceApplication.class).web(WebApplicationType.SERVLET).run(
            "--server.port=0",
            "--spring.datasource.url=" + url(database),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword()
        ).close();
    }

    /** Tables, constraints and indexes as PostgreSQL describes them, without Flyway's own table. */
    private static String schema(String database) throws Exception {
        var dump = POSTGRES.execInContainer("pg_dump", "--schema-only", "--no-owner", "-T", "flyway_schema_history",
            "-U", POSTGRES.getUsername(), database);
        assertEquals(0, dump.getExitCode(), dump.getStderr());
        assertTrue(dump.getStdout().contains("CREATE TABLE public.notifications"));
        // The restrict and unrestrict lines carry a random token on each dump.
        return dump.getStdout().lines().filter(line -> !line.startsWith("\\")).collect(Collectors.joining("\n"));
    }

    private static List<String> rows(String database) {
        var source = new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword());
        return new JdbcTemplate(source).queryForList("""
            SELECT to_jsonb(n)::text FROM notifications n
            UNION ALL SELECT to_jsonb(p)::text FROM notification_payloads p
            UNION ALL SELECT to_jsonb(i)::text FROM inbox_events i
            UNION ALL SELECT to_jsonb(r)::text FROM rejected_kafka_messages r
            UNION ALL SELECT to_jsonb(c)::text FROM invitation_closures c
            ORDER BY 1""", String.class);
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
