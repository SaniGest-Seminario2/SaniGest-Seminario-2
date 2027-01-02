package com.sanigest.customer.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.customer.CustomerServiceApplication;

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
        assertEquals(2, before.size());

        startService("fresh");
        startService("existing");

        assertEquals(schema("fresh"), schema("existing"));
        var after = rows("existing");
        assertEquals(before.stream().map(row -> row.replace("\"República Dominicana\"", "\"DO\"")).toList(), after);
        // Second startup: nothing pending and nothing changes.
        startService("existing");
        assertEquals(after, rows("existing"));
    }

    @Test
    void turnsTheNamesOfTheCountriesIntoCodesInEitherLanguage() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        execute("existing", "UPDATE customers SET country = CASE customer_type WHEN 'INDIVIDUAL' THEN ' haití ' ELSE 'United States' END");

        startService("existing");

        assertEquals(List.of("HT", "US"), jdbc("existing").queryForList("SELECT country FROM customers ORDER BY country", String.class));
    }

    @Test
    void doesNotStartWithACountryItDoesNotKnow() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        execute("existing", "UPDATE customers SET country = 'Rep. Dom.' WHERE customer_type = 'INDIVIDUAL'");

        var failure = assertThrows(Exception.class, () -> startService("existing"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("Unknown countries in customers: Rep. Dom."), cause.getMessage());
        assertEquals(1, jdbc("existing").queryForObject("SELECT count(*) FROM customers WHERE country = 'Rep. Dom.'", Integer.class));
    }

    @Test
    void doesNotStartIfTheSchemaDoesNotMatchTheEntities() throws Exception {
        startService("fresh");
        execute("fresh", "ALTER TABLE customers DROP COLUMN notes");

        var failure = assertThrows(Exception.class, () -> startService("fresh"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("missing column [notes] in table [customers]"), cause.getMessage());
    }

    private static void startService(String database) {
        new SpringApplicationBuilder(CustomerServiceApplication.class).web(WebApplicationType.SERVLET).run(
            "--server.port=0",
            "--spring.datasource.url=" + url(database),
            "--spring.datasource.username=" + POSTGRES.getUsername(),
            "--spring.datasource.password=" + POSTGRES.getPassword(),
            "--spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
            "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/certs"
        ).close();
    }

    /** Tables, constraints and indexes as PostgreSQL describes them, without Flyway's own table. */
    private static String schema(String database) throws Exception {
        var dump = POSTGRES.execInContainer("pg_dump", "--schema-only", "--no-owner", "-T", "flyway_schema_history",
            "-U", POSTGRES.getUsername(), database);
        assertEquals(0, dump.getExitCode(), dump.getStderr());
        assertTrue(dump.getStdout().contains("CREATE TABLE public.customers"));
        // The restrict and unrestrict lines carry a random token on each dump.
        return dump.getStdout().lines().filter(line -> !line.startsWith("\\")).collect(Collectors.joining("\n"));
    }

    private static List<String> rows(String database) {
        return jdbc(database).queryForList("SELECT to_jsonb(c)::text FROM customers c ORDER BY id", String.class);
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword()));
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
