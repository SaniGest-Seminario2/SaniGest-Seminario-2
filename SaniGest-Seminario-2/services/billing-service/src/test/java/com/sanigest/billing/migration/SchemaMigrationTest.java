package com.sanigest.billing.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.billing.BillingServiceApplication;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementType;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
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
        assertEquals(37, before.size());

        startService("fresh");
        startService("existing");

        assertEquals(schema("fresh"), schema("existing"));
        assertEquals(before, asBefore(rows("existing")));
        // Second startup: nothing pending and nothing changes.
        var after = rows("existing");
        startService("existing");
        assertEquals(after, rows("existing"));
    }

    /** With the names V3 and V7 turned into codes, to compare the rest. */
    private static List<String> asBefore(List<String> rows) {
        return rows.stream().map(row -> row.replace("\"GOODS_PURCHASE\"", "\"Compras de mercancía\"")
            .replace("\"OTHER_INCOME\"", "\"Otros ingresos\"").replace("\"source_number\": null, ", "")
            .replace("\"code\": \"GENERAL_CASH\", \"name\": null", "\"code\": \"GENERAL_CASH\", \"name\": \"Caja general\"")).toList();
    }

    private static final Map<String, String> MANUAL = Map.of("Aportación de socios", "OWNER_CONTRIBUTION",
        "Préstamo recibido", "LOAN_RECEIVED", "Intereses bancarios", "BANK_INTEREST", "Otros ingresos", "OTHER_INCOME",
        "Retiro de socios", "OWNER_WITHDRAWAL", "Amortización de préstamo", "LOAN_REPAYMENT", "Comisiones bancarias", "BANK_FEES",
        "Pago de impuestos", "TAX_PAYMENT", "Otros egresos", "OTHER_EXPENSE");
    private static final Map<String, String> PURCHASES = Map.ofEntries(Map.entry("Compras de mercancía", "GOODS_PURCHASE"),
        Map.entry("Devoluciones de proveedores", "SUPPLIER_REFUND"), Map.entry("Electricidad", "ELECTRICITY"),
        Map.entry("Alquiler", "RENT"), Map.entry("Internet y telefonía", "TELECOM"), Map.entry("Transporte", "TRANSPORT"),
        Map.entry("Mantenimiento", "MAINTENANCE"), Map.entry("Publicidad", "ADVERTISING"),
        Map.entry("Servicios profesionales", "PROFESSIONAL_SERVICES"), Map.entry("Otros gastos", "OTHER_OPERATING_EXPENSE"),
        Map.entry("Equipos informáticos", "IT_EQUIPMENT"), Map.entry("Mobiliario", "FURNITURE"),
        Map.entry("Maquinaria", "MACHINERY"), Map.entry("Vehículos", "VEHICLES"), Map.entry("Otros activos", "OTHER_ASSET"),
        Map.entry("Devoluciones de activos", "ASSET_REFUND"));

    /** Each name becomes its code with the same money, and a sentence nobody wrote, its number. */
    @Test
    void turnsTheNamesOfTheCategoriesIntoCodes() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        var jdbc = jdbc("existing");
        jdbc.update("DELETE FROM reconciled_movements");
        jdbc.update("DELETE FROM manual_movements");
        jdbc.update("DELETE FROM supplier_payment_movements");
        int amount = 0;
        var expected = new ArrayList<String>();
        for (var entry : MANUAL.entrySet()) {
            String type = MovementCategory.manual(MovementType.INCOME).contains(MovementCategory.valueOf(entry.getValue()))
                ? "INCOME" : "EXPENSE";
            jdbc.update("""
                INSERT INTO manual_movements (id, company_id, number, type, movement_date, category, concept, method, account_id,
                                              amount, idempotency_key, created_by, created_by_name, created_at)
                VALUES (gen_random_uuid(), 10, 'MOV-' || ?, ?, '2026-12-05', ?, 'Pago de CMP-000001', 'CASH',
                        '11111111-1111-1111-1111-111111111111', ?, gen_random_uuid(), gen_random_uuid(), 'Ana', now())""",
                ++amount, type, entry.getKey(), amount);
            expected.add(entry.getValue() + " " + amount + ".00");
        }
        for (var entry : PURCHASES.entrySet()) {
            supplierPayment(jdbc, "Papel", entry.getKey(), ++amount, null);
            expected.add(entry.getValue() + " " + amount + ".00");
        }
        supplierPayment(jdbc, "Pago de CMP-000012", "Transporte", 100, null);
        supplierPayment(jdbc, "Devolución de CMP-000013", "Devoluciones de proveedores", 101, "CREDIT");
        supplierPayment(jdbc, "Nota de débito de CMP-000014", "Transporte", 102, "DEBIT");
        supplierPayment(jdbc, "Pago de luz", "Electricidad", 103, null);

        startService("existing");

        assertEquals(expected.stream().sorted().toList(), jdbc.queryForList("SELECT category || ' ' || amount FROM"
            + " (SELECT category, amount FROM manual_movements UNION ALL SELECT category, amount FROM supplier_payment_movements) m"
            + " WHERE amount < 100", String.class).stream().sorted().toList());
        assertEquals(List.of("CMP-000012", "CMP-000013", "CMP-000014", "Pago de luz"), jdbc.queryForList(
            "SELECT concat_ws(' ', concept, source_number) FROM supplier_payment_movements WHERE amount >= 100 ORDER BY amount",
            String.class));
        assertEquals(MANUAL.size(), jdbc.queryForObject("SELECT count(*) FROM manual_movements WHERE concept = 'Pago de CMP-000001'",
            Integer.class));
    }

    @Test
    void takesTheSpanishNameFromTheInitialAccountsTheCompanyDidNotRename() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        var jdbc = jdbc("existing");
        jdbc.update("""
            INSERT INTO money_accounts (id, company_id, code, name, type, active, created_at)
            SELECT gen_random_uuid(), 20, code, name, 'CASH', TRUE, now()
            FROM (VALUES ('GENERAL_CASH', 'Mostrador'), ('PETTY_CASH', 'Caja chica'),
                         ('CARDS_RECEIVABLE', 'Tarjetas por liquidar'), (NULL, 'Caja general')) AS accounts (code, name)""");

        startService("existing");

        assertEquals(List.of("CARDS_RECEIVABLE: null", "GENERAL_CASH: Mostrador", "PETTY_CASH: null", "null: Caja general"),
            jdbc.queryForList("SELECT concat(coalesce(code, 'null'), ': ', coalesce(name, 'null')) FROM money_accounts"
                + " WHERE company_id = 20 ORDER BY code NULLS LAST", String.class));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
            "UPDATE money_accounts SET name = NULL WHERE company_id = 20 AND code IS NULL"));
    }

    @Test
    void turnsTheNoticeOfTheDgiiIntoACodeAndKeepsWhatTheDgiiWrote() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        var jdbc = jdbc("existing");
        String waiting = "La DGII no responde. Se reintenta automáticamente";
        jdbc.update("UPDATE ncf_voids SET message = ?", waiting);
        jdbc.update("UPDATE electronic_invoices SET message = CASE WHEN document_type IS NULL THEN ? ELSE 'Otro motivo' END", waiting);

        startService("existing");

        assertEquals(List.of("NOT_RESPONDING"), jdbc.queryForList("SELECT message FROM ncf_voids", String.class));
        assertEquals(List.of("NOT_RESPONDING", "Otro motivo"),
            jdbc.queryForList("SELECT message FROM electronic_invoices ORDER BY document_type NULLS FIRST", String.class));
    }

    @Test
    void doesNotStartWithACategoryItDoesNotKnow() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        supplierPayment(jdbc("existing"), "Papel", "Categoría rara", 1, null);

        var failure = assertThrows(Exception.class, () -> startService("existing"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("supplier_payment_movements: Categoría rara"), cause.getMessage());
        assertEquals(1, jdbc("existing").queryForObject(
            "SELECT count(*) FROM supplier_payment_movements WHERE category = 'Categoría rara'", Integer.class));
    }

    private static void supplierPayment(JdbcTemplate jdbc, String concept, String category, int amount, String noteKind) {
        jdbc.update("""
            INSERT INTO supplier_payment_movements (payment_id, company_id, number, payment_date, concept, category, method,
                                                    amount, supplier_name, purchase_id, created_at, received_at, note_kind)
            VALUES (gen_random_uuid(), 10, 'PAG-000001', '2026-12-05', ?, ?, 'CASH', ?, 'Suministros', gen_random_uuid(),
                    now(), now(), ?)""", concept, category, amount, noteKind);
    }

    @Test
    void doesNotStartIfTheSchemaDoesNotMatchTheEntities() throws Exception {
        startService("fresh");
        execute("fresh", "ALTER TABLE invoices DROP COLUMN notes");

        var failure = assertThrows(Exception.class, () -> startService("fresh"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("missing column [notes] in table [invoices]"), cause.getMessage());
    }

    private static void startService(String database) {
        new SpringApplicationBuilder(BillingServiceApplication.class).web(WebApplicationType.SERVLET).run(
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
        assertTrue(dump.getStdout().contains("CREATE TABLE public.invoices"));
        // The restrict and unrestrict lines carry a random token on each dump.
        return dump.getStdout().lines().filter(line -> !line.startsWith("\\")).collect(Collectors.joining("\n"));
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    /** Without the columns V2, V5, V6, V8, V9, V10, V11, V12 and V13 add, but only while they say nothing: a value in them would show up as a difference. */
    private static List<String> rows(String database) {
        var jdbc = jdbc(database);
        var rows = new ArrayList<String>();
        for (String table : jdbc.queryForList("SELECT tablename FROM pg_tables WHERE schemaname = 'public'"
                + " AND tablename <> 'flyway_schema_history' ORDER BY tablename", String.class)) {
            rows.addAll(jdbc.queryForList("SELECT '" + table + " ' || to_jsonb(t)::text FROM " + table + " t ORDER BY 1",
                String.class));
        }
        return rows.stream().map(row -> row.replace("\"warehouse_id\": null, ", "").replace("\"lot\": null, ", "")
            .replace("\"serials\": [], ", "").replace("\"tax_type\": null, ", "").replace("\"category_id\": null, ", "")
            .replace("\"parent_id\": null, ", "").replace("\"parent_name\": null, ", "")
            .replace("\"price_list_id\": null, ", "").replace("\"price_list_name\": null, ", "")
            .replace("\"original_price\": null, ", "")
            .replace("\"unit_factor\": 1.000000, ", "").replace(", \"unit_factor\": 1.000000", "")).toList();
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
