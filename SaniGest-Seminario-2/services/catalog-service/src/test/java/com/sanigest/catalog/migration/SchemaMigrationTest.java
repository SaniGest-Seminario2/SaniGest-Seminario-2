package com.sanigest.catalog.migration;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.CatalogServiceApplication;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.support.StockChecks;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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
        var tables = tables("existing");
        // The fixed category became the id of a row: keepsTheCategoryOfEveryProduct checks it.
        tables.get("products").remove("category");
        var before = rows("existing", tables);
        assertEquals(9, before.size());

        startService("fresh");
        startService("existing");

        assertEquals(schema("fresh"), schema("existing"));
        // The only new rows are the ones that give the stock its value.
        assertEquals(before, rows("existing", tables).stream().filter(row -> !row.contains("\"REVALUATION\"")).toList());
        // Second startup: nothing pending and nothing changes.
        var after = rows("existing");
        startService("existing");
        assertEquals(after, rows("existing"));
    }

    /** Everything a company had goes to its default warehouse, and the totals do not change. */
    @Test
    void movesTheStockOfEachCompanyToItsDefaultWarehouse() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        execute("existing", """
            INSERT INTO public.products (id, company_id, type, name, sku, unit, cost, price, tax_rate, tax_exempt,
                                         track_inventory, current_stock, min_stock, max_stock, location, available_for_sale,
                                         available_for_purchase, status, created_by, created_at, updated_at, version)
            SELECT gen_random_uuid(), 20, 'PRODUCT', 'Papel ' || n, 'PAP-' || n, 'UNIT', 1, 2, 18, FALSE, TRUE,
                   n * 2.5, n, 100, 'Pasillo ' || n, TRUE, TRUE, 'ACTIVE', gen_random_uuid(), now(), now(), 0
            FROM generate_series(0, 3) n;
            INSERT INTO public.stock_reservations (reservation_id, company_id, product_id, quantity, expires_at)
            SELECT gen_random_uuid(), 20, id, 1, now() + interval '1 hour' FROM public.products WHERE sku = 'PAP-2';
            -- Its products no longer exist: only the history is left.
            INSERT INTO public.stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
            VALUES (30, gen_random_uuid(), 'INITIAL', 1, 1, now());""");

        startService("existing");

        var jdbc = jdbc("existing");
        assertEquals(List.of("10 ALM-01 true true", "20 ALM-01 true true", "30 ALM-01 true true"), jdbc.queryForList(
            "SELECT company_id || ' ' || code || ' ' || active || ' ' || is_default FROM warehouses WHERE name IS NULL ORDER BY 1",
            String.class));
        StockChecks.assertTotalsMatchLevels(jdbc);
        assertEquals(List.of("PAP-0 0.0000 0.0000 100.0000 Pasillo 0", "PAP-1 2.5000 1.0000 100.0000 Pasillo 1",
            "PAP-2 5.0000 2.0000 100.0000 Pasillo 2", "PAP-3 7.5000 3.0000 100.0000 Pasillo 3", "TIN-1 4.0000 1.0000 - -"),
            jdbc.queryForList("""
                SELECT concat_ws(' ', p.sku, l.on_hand, l.min_stock, coalesce(l.max_stock::text, '-'), coalesce(l.location, '-'))
                FROM stock_levels l JOIN products p ON p.id = l.product_id AND p.company_id = l.company_id
                JOIN warehouses w ON w.id = l.warehouse_id AND w.company_id = l.company_id ORDER BY 1""", String.class));
        for (String table : List.of("stock_movements", "stock_reservations", "stock_adjustments")) {
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table + " t WHERE NOT EXISTS (SELECT 1 FROM warehouses w"
                + " WHERE w.id = t.warehouse_id AND w.company_id = t.company_id AND w.is_default)", Integer.class), table);
        }
    }

    /** The returns get their own kind, the history adds up and the stock is worth its units at the cost of the record. */
    @Test
    void givesTheStockItsValueAndRepairsTheHistory() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        execute("existing", """
            INSERT INTO public.products (id, company_id, type, name, sku, unit, cost, price, tax_rate, tax_exempt,
                                         track_inventory, current_stock, min_stock, available_for_sale,
                                         available_for_purchase, status, created_by, created_at, updated_at, version)
            SELECT ('00000000-0000-0000-0000-00000000000' || n)::uuid, 20, 'PRODUCT', 'Papel ' || n, 'PAP-' || n, 'UNIT',
                   CASE n WHEN 1 THEN 3.33 ELSE 0 END, 9, 18, FALSE, TRUE, 2.5, 0, TRUE, TRUE, 'ACTIVE', gen_random_uuid(),
                   now(), now(), 0
            FROM generate_series(1, 2) n;
            INSERT INTO public.stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
            SELECT 20, '00000000-0000-0000-0000-000000000001', kind, quantity, stock_after, now()
            FROM (VALUES (1, 'INITIAL', 5, 5), (2, 'SALES_INVOICE', -8, 0), (3, 'SALES_INVOICE', -1, 0),
                         (4, 'SALES_INVOICE', 2, 2), (5, 'PURCHASE', 1.5, 3.5), (6, 'PURCHASE', -1, 2.5))
                m (n, kind, quantity, stock_after) ORDER BY n;
            INSERT INTO public.stock_movements (company_id, product_id, kind, quantity, stock_after, occurred_at)
            VALUES (20, '00000000-0000-0000-0000-000000000002', 'OPENING', 2.5, 2.5, now());""");

        startService("existing");

        var jdbc = jdbc("existing");
        assertEquals(List.of("INITIAL 5.0000 - -", "SALE -5.0000 3.0000 -", "SALE 0.0000 1.0000 -", "CUSTOMER_RETURN 2.0000 - -",
            "PURCHASE 1.5000 - -", "SUPPLIER_RETURN -1.0000 - -", "REVALUATION 0.0000 - 8.33"), jdbc.queryForList("""
                SELECT concat_ws(' ', kind, quantity, coalesce(missing::text, '-'), coalesce(value::text, '-'))
                FROM stock_movements WHERE product_id = '00000000-0000-0000-0000-000000000001' ORDER BY id""", String.class));
        assertEquals(List.of("PAP-1 8.33 3.330000", "PAP-2 0.00 0.000000", "TIN-1 400.00 100.000000"), jdbc.queryForList(
            "SELECT concat_ws(' ', sku, inventory_value, average_cost) FROM products WHERE track_inventory ORDER BY 1",
            String.class));
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    /** Every company that had products gets the eight categories, and each product keeps the one it had. */
    @Test
    void keepsTheCategoryOfEveryProduct() throws Exception {
        execute("existing", new ClassPathResource("db/before-flyway.sql").getContentAsString(StandardCharsets.UTF_8));
        execute("existing", """
            INSERT INTO public.products (id, company_id, type, name, sku, category, unit, cost, price, tax_rate, tax_exempt,
                                         track_inventory, available_for_sale, available_for_purchase, status, created_by,
                                         created_at, updated_at, version)
            SELECT gen_random_uuid(), company, 'PRODUCT', 'Articulo', 'ART-' || coalesce(category, 'NONE'), category, 'UNIT', 1, 2, 18,
                   FALSE, FALSE, TRUE, TRUE, 'ACTIVE', gen_random_uuid(), now(), now(), 0
            FROM unnest(ARRAY[20, 30]) company, unnest(ARRAY['OFFICE_SUPPLIES', 'TECHNOLOGY', 'MERCHANDISE', 'FOOD_AND_BEVERAGES',
                'CONSULTING', 'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER', NULL]) category;""");

        startService("existing");

        var jdbc = jdbc("existing");
        assertEquals(List.of("10 8", "20 8", "30 8"), jdbc.queryForList("SELECT company_id || ' ' || count(*) FROM product_categories"
            + " WHERE active AND name IS NULL GROUP BY company_id ORDER BY 1", String.class));
        assertEquals(18, jdbc.queryForObject("SELECT count(*) FROM products p LEFT JOIN product_categories c ON c.id = p.category_id"
            + " AND c.company_id = p.company_id WHERE p.sku = 'ART-' || coalesce(c.system_code, 'NONE')", Integer.class));
        // The kinds of the migration are those of the code.
        for (var category : SystemCategory.values()) {
            assertEquals(List.of(category.kind().name()), jdbc.queryForList("SELECT DISTINCT kind FROM product_categories"
                + " WHERE system_code = ?", String.class, category.name()));
        }
    }

    @Test
    void doesNotStartIfTheSchemaDoesNotMatchTheEntities() throws Exception {
        startService("fresh");
        execute("fresh", "ALTER TABLE products DROP COLUMN location CASCADE");

        var failure = assertThrows(Exception.class, () -> startService("fresh"));

        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertTrue(cause.getMessage().contains("missing column [location] in table [products]"), cause.getMessage());
    }

    private static void startService(String database) {
        new SpringApplicationBuilder(CatalogServiceApplication.class).web(WebApplicationType.SERVLET).run(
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
        assertTrue(dump.getStdout().contains("CREATE TABLE public.products"));
        // The restrict and unrestrict lines carry a random token on each dump.
        return dump.getStdout().lines().filter(line -> !line.startsWith("\\")).collect(Collectors.joining("\n"));
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    /** Tables with their columns. */
    private static Map<String, List<String>> tables(String database) {
        var tables = new TreeMap<String, List<String>>();
        jdbc(database).query("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = 'public'"
            + " AND table_name <> 'flyway_schema_history' ORDER BY table_name, column_name", row -> {
                tables.computeIfAbsent(row.getString(1), table -> new ArrayList<>()).add(row.getString(2));
            });
        return tables;
    }

    private static List<String> rows(String database) {
        return rows(database, tables(database));
    }

    /** Rows of those tables, only with those columns: what later migrations added is left out. */
    private static List<String> rows(String database, Map<String, List<String>> tables) {
        var rows = new ArrayList<String>();
        tables.forEach((table, columns) -> rows.addAll(jdbc(database).queryForList("SELECT '" + table + " ' || to_jsonb(t)::text"
            + " FROM (SELECT " + String.join(", ", columns) + " FROM " + table + ") t ORDER BY 1", String.class)));
        return rows;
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
