package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.catalog.worker.ProductCostBackfill;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real persistence and queries in PostgreSQL with the schema of the Flyway migrations. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ProductServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private ProductService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ProductCostBackfill backfill;

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE warehouses, stock_levels, stock_reservations, stock_adjustments, stock_adjustment_lines,"
            + " products, product_sku_counters, stock_movements, outbox_events CASCADE");
    }

    // === Cost to Analytics ===

    /** Initial stock and cost of each event, in order. */
    private List<String> costs() {
        return jdbc.queryForList("SELECT payload->'data'->>'openingStock' || ' a ' || (payload->'data'->>'unitCost') "
            + "FROM outbox_events WHERE topic = 'catalog.product-costs.v1' AND partition_key = '10' "
            + "ORDER BY created_at, (payload->>'occurredAt')", String.class);
    }

    @Test
    void publishesTheOpeningCostAndItsChanges() {
        var product = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        service.create(service(10, "Consultoría", null), ACTOR);
        assertEquals(List.of("3 a 850"), costs());

        var renamed = service.update(new UpdateProductCommand(product.getId(), product.getVersion(),
            withCost(tracked(10, "Tinta negra", "TIN-1", null, "5"), "850.00")), ACTOR);
        assertEquals(1, costs().size());
        service.update(new UpdateProductCommand(product.getId(), renamed.getVersion(),
            withCost(tracked(10, "Tinta negra", "TIN-1", null, "5"), "900.50")), ACTOR);
        assertEquals(List.of("3 a 850", "3 a 900.5"), costs());
    }

    @Test
    void theBackfillPublishesEachOlderProductOnce() {
        service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        service.create(untracked(10, "Sin control", null), ACTOR);
        jdbc.update("DELETE FROM outbox_events");

        assertEquals(2, backfill.run());
        assertEquals(0, backfill.run());
        assertEquals(List.of("0 a 10", "3 a 850"), costs().stream().sorted().toList());
    }

    // === Creation ===

    @Test
    void persistsWithAuditFieldsAndInitialStock() {
        var created = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        var stored = service.get(10, created.getId());
        assertEquals(ACTOR, stored.getCreatedBy());
        assertEquals(stored.getCreatedAt(), stored.getUpdatedAt());
        assertEquals(0, stored.getVersion());
        assertEquals(0, stored.getCurrentStock().compareTo(dec("3")));
        assertEquals(StockStatus.LOW, stored.getStockStatus());
        assertEquals(0, service.create(tracked(10, "Sin inicial", null, null, null), ACTOR).getCurrentStock().signum());
        assertNull(service.create(untracked(10, "Sin control", null), ACTOR).getCurrentStock());
    }

    @Test
    void theOpeningStockEntersTheChosenWarehouse() {
        service.create(tracked(10, "Papel", "PAP-1", "1", "5"), ACTOR);
        UUID branch = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        var product = service.create(inWarehouse(tracked(10, "Tinta", "TIN-1", "3", "5"), branch), ACTOR);

        assertEquals(List.of("3 5 Pasillo 1 " + branch), jdbc.queryForList("SELECT trim_scale(on_hand) || ' ' || trim_scale(min_stock) || ' ' || "
            + "location || ' ' || warehouse_id FROM stock_levels WHERE product_id = ?", String.class, product.getId()));
        assertEquals(branch, jdbc.queryForObject("SELECT warehouse_id FROM stock_movements WHERE product_id = ? AND kind = 'INITIAL'",
            UUID.class, product.getId()));

        UUID foreign = StockChecks.addWarehouse(jdbc, 20, "ALM-02", "Otra empresa");
        jdbc.update("UPDATE warehouses SET active = false WHERE id = ?", branch);
        for (var expected : java.util.Map.of(foreign, "warehouseNotFound", branch, "warehouseInactive").entrySet()) {
            var rejected = assertThrows(ServiceException.class, () -> service.create(
                inWarehouse(tracked(10, "Cable", "CAB-1", "3", "5"), expected.getKey()), ACTOR));
            assertEquals("warehouseId: " + expected.getValue(), rejected.getMessage());
        }
        assertEquals(2, service.getSummary(10).total(), "a rejected one is not recorded");
    }

    @Test
    void importSkipsExistingProductsSoRepeatingItNeverDuplicates() {
        service.create(untracked(10, "Papel", "PAP-1"), ACTOR);
        service.create(untracked(20, "Tinta", "TIN-1"), ACTOR);
        var rows = List.of(tracked(10, "Tinta", "TIN-1", "3", "5"), untracked(10, "Otro nombre", "pap-1"),
            untracked(10, "PAPEL", null), service(10, "Consultoría", null));

        var check = service.importAll(10, rows, ACTOR, true);
        assertEquals(new ImportResult(2, List.of(1, 2)), check);
        assertEquals(1, service.getSummary(10).total());

        assertEquals(check, service.importAll(10, rows, ACTOR, false));
        assertEquals(new ImportResult(0, List.of(0, 1, 2, 3)), service.importAll(10, rows, ACTOR, false));
        assertEquals(3, service.getSummary(10).total());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM stock_movements m JOIN products p ON p.id = m.product_id "
            + "WHERE p.company_id = 10 AND m.kind = 'INITIAL' AND m.quantity = 3", Integer.class));
    }

    @Test
    void aGeneratedSkuNeverTakesTheOneOfALaterRow() {
        var rows = List.of(untracked(10, "Sin código", null), untracked(10, "Con código", "PRO-001"));
        assertEquals(new ImportResult(2, List.of()), service.importAll(10, rows, ACTOR, false));
        assertEquals(List.of("PRO-001", "PRO-002"),
            jdbc.queryForList("SELECT sku FROM products ORDER BY sku", String.class));
    }

    @Test
    void generatesSkusPerCompanySkippingTheOnesTyped() {
        assertEquals("PRO-001", service.create(untracked(10, "A", null), ACTOR).getSku());
        service.create(untracked(10, "B", "ser-002"), ACTOR);
        assertEquals("SER-003", service.create(service(10, "C", null), ACTOR).getSku());
        assertEquals("SER-001", service.create(service(20, "C", null), ACTOR).getSku());
    }

    @Test
    void concurrentCreationsNeverShareAGeneratedSku() throws Exception {
        int count = 8;
        var start = new CyclicBarrier(count);
        var skus = new HashSet<String>();
        try (var pool = Executors.newFixedThreadPool(count)) {
            List<Future<String>> results = IntStream.range(0, count).mapToObj(index -> pool.submit(() -> {
                start.await();
                return service.create(untracked(10, "P" + index, null), ACTOR).getSku();
            })).toList();
            for (var result : results) skus.add(result.get());
        }
        assertEquals(count, skus.size());
        assertTrue(skus.contains("PRO-008"), skus.toString());
    }

    @Test
    void skuIsUniquePerCompanyIgnoringCase() {
        service.create(untracked(10, "A", "abc-1"), ACTOR);
        assertConflict(ProductErrors.DUPLICATE_SKU, () -> service.create(untracked(10, "B", "ABC-1"), ACTOR));
        assertDoesNotThrow(() -> service.create(untracked(20, "B", "ABC-1"), ACTOR));
    }

    @Test
    void theIndexResolvesConcurrentCreationsWithTheSameSku() throws Exception {
        var start = new CyclicBarrier(2);
        Callable<Boolean> create = () -> {
            start.await();
            try {
                service.create(untracked(10, "A", "ABC-1"), ACTOR);
                return true;
            } catch (ServiceException exception) {
                assertEquals(ProductErrors.DUPLICATE_SKU, exception.getMessage());
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(create);
            var second = pool.submit(create);
            assertTrue(first.get() ^ second.get());
        }
    }

    @Test
    void databaseEnforcesTheSameRulesAsThePolicy() {
        var plain = service.create(service(10, "A", null), ACTOR).getId();
        for (String change : List.of("barcode = '1'", "track_inventory = true, current_stock = 0", "min_stock = 1",
                "cost = -1", "tax_rate = 17", "company_id = 0")) {
            assertRejected(change, plain);
        }
        var tracked = service.create(tracked(10, "B", null, "1", "5"), ACTOR).getId();
        for (String change : List.of("current_stock = NULL", "max_stock = 4")) {
            assertRejected(change, tracked);
        }
    }

    // === Default warehouse ===

    @AfterEach
    void theTotalIsTheSumOfTheWarehouses() {
        StockChecks.assertTotalsMatchLevels(jdbc);
    }

    @Test
    void theRecordsStockDataGoesToTheDefaultWarehouse() {
        var ink = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        service.create(service(10, "Consulta", "CON-1"), ACTOR);
        assertEquals(List.of("ALM-01 3.0000 5.0000 Pasillo 1 v0"), levels(ink));

        service.update(update(ink, 0, tracked(10, "Tinta negra", "TIN-1", null, "5")), ACTOR);
        assertEquals(List.of("ALM-01 3.0000 5.0000 Pasillo 1 v0"), levels(ink)); // the name is not stock data
        service.update(update(ink, 1, tracked(10, "Tinta negra", "TIN-1", null, "2")), ACTOR);
        assertEquals(List.of("ALM-01 3.0000 2.0000 Pasillo 1 v1"), levels(ink));

        var plain = service.create(untracked(10, "Folleto", "FOL-1"), ACTOR);
        assertEquals(List.of(), levels(plain));
        service.update(update(plain, 0, tracked(10, "Folleto", "FOL-1", null, "1")), ACTOR);
        assertEquals(List.of("ALM-01 0.0000 1.0000 Pasillo 1 v0"), levels(plain));
        service.update(update(plain, 1, untracked(10, "Folleto", "FOL-1")), ACTOR);
        assertEquals(List.of(), levels(plain));
    }

    @Test
    void simultaneousFirstProductsShareOneDefaultWarehousePerCompany() throws Exception {
        var ready = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(6)) {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Product>>();
            for (int i = 0; i < 6; i++) {
                var command = tracked(i < 5 ? 10 : 20, "Artículo " + i, "ART-" + i, "1", "1");
                results.add(pool.submit(() -> {
                    ready.await();
                    return service.create(command, ACTOR);
                }));
            }
            ready.countDown();
            for (var result : results) result.get();
        }
        assertEquals(List.of(10L, 20L), jdbc.queryForList("SELECT company_id FROM warehouses ORDER BY 1", Long.class));
    }

    @Test
    void theDatabaseRejectsAnInvalidWarehouse() {
        var ink = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        UUID foreign = StockChecks.addWarehouse(jdbc, 20, "ALM-02", "Otra");
        UUID second = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        // Another company's warehouse, a second default, an inactive default, and a repeated code and name.
        assertThrows(DataIntegrityViolationException.class, () -> StockChecks.enter(jdbc, ink.getId(), foreign, "1"));
        for (String change : List.of("is_default = TRUE", "code = 'alm-01'")) {
            assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("UPDATE warehouses SET " + change + " WHERE id = ?", second), change);
        }
        assertThrows(DataIntegrityViolationException.class,
            () -> jdbc.update("UPDATE warehouses SET active = FALSE WHERE company_id = 10 AND is_default"));
        assertThrows(DataIntegrityViolationException.class, () -> StockChecks.addWarehouse(jdbc, 10, "ALM-03", "SUCURSAL"));
        // One with movements cannot be deleted.
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("DELETE FROM warehouses WHERE company_id = 10"));
    }

    private List<String> levels(Product product) {
        return jdbc.queryForList("SELECT w.code || ' ' || l.on_hand || ' ' || l.min_stock || ' ' || l.location || ' v' || l.version"
            + " FROM stock_levels l JOIN warehouses w ON w.id = l.warehouse_id WHERE l.product_id = ?", String.class, product.getId());
    }

    // === Edit ===

    @Test
    void updateReplacesEditableFieldsKeepsStockAndIncrementsTheVersion() {
        var created = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        var updated = service.update(update(created, 0, tracked(10, "Tinta negra", "tin-1", null, "2")), ACTOR);

        var stored = service.get(10, created.getId());
        assertEquals("Tinta negra", stored.getName());
        assertEquals("tin-1", stored.getSku());
        assertEquals(0, stored.getCurrentStock().compareTo(dec("3")));
        assertEquals(StockStatus.AVAILABLE, stored.getStockStatus());
        assertEquals(1, stored.getVersion());
        assertEquals(created.getCreatedAt(), stored.getCreatedAt());
        // What the PUT returns is the same as what the next GET will read.
        assertEquals(stored.getVersion(), updated.getVersion());
        assertEquals(stored.getUpdatedAt(), updated.getUpdatedAt());
    }

    /** Decimals are read with 4 places and arrive without zeros: the scale does not count as a change. */
    @Test
    void savingWithoutChangesKeepsTheVersion() {
        var created = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        var same = service.update(update(created, 0, tracked(10, "Tinta", "TIN-1", null, "5")), ACTOR);
        assertEquals(0, same.getVersion());
        assertEquals(created.getUpdatedAt(), same.getUpdatedAt());
    }

    @Test
    void trackingStartsAtZeroAndStopsOnlyWithoutStock() {
        var plain = service.create(untracked(10, "A", "A"), ACTOR);
        var started = service.update(update(plain, 0, tracked(10, "A", "A", null, "5")), ACTOR);
        assertEquals(0, started.getCurrentStock().signum());
        assertEquals(StockStatus.OUT_OF_STOCK, started.getStockStatus());
        assertNull(service.update(update(plain, 1, untracked(10, "A", "A")), ACTOR).getCurrentStock());

        var stocked = service.create(tracked(10, "B", "B", "1", null), ACTOR);
        var exception = assertThrows(ServiceException.class,
            () -> service.update(update(stocked, 0, untracked(10, "B", "B")), ACTOR));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        exception = assertThrows(ServiceException.class, () -> service.update(update(plain, 2, service(10, "A", "A")), ACTOR));
        assertEquals("type: itemTypeLocked", exception.getMessage());
    }

    @Test
    void staleVersionDuplicateSkuAndOtherCompanyAreRejected() {
        service.create(untracked(10, "A", "A"), ACTOR);
        var product = service.create(untracked(10, "B", "B"), ACTOR);
        assertConflict(ProductErrors.DUPLICATE_SKU, () -> service.update(update(product, 0, untracked(10, "B", "a")), ACTOR));
        service.update(update(product, 0, untracked(10, "B2", "B")), ACTOR);
        assertConflict(ProductErrors.VERSION_CONFLICT,
            () -> service.update(update(product, 0, untracked(10, "B3", "B")), ACTOR));

        for (Executable action : List.<Executable>of(() -> service.get(20, product.getId()),
                () -> service.update(update(product, 1, untracked(20, "B", "B")), ACTOR),
                () -> service.get(10, UUID.randomUUID()))) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, action).getCode());
        }
        assertEquals("B2", service.get(10, product.getId()).getName());
    }

    @Test
    void updateWithoutSkuGeneratesOne() {
        var created = service.create(untracked(10, "A", "A"), ACTOR);
        assertEquals("PRO-001", service.update(update(created, 0, untracked(10, "A", null)), ACTOR).getSku());
    }

    // === List and summary ===

    @Test
    void listFiltersSearchesSortsAndIsolatesCompanies() {
        seed();
        assertEquals(List.of("Café", "cartucho", "Consultoría fiscal", "Papel", "Portátil", "Sin control 100%"),
            names(query("", null, null, null)));
        assertEquals(List.of("Consultoría fiscal"), names(query("", ProductType.SERVICE, null, null)));
        assertEquals(List.of("Papel"), names(query("", null, null, ProductStatus.INACTIVE)));

        assertEquals(List.of("Café"), names(query("CAFE", null, null, null)));
        assertEquals(List.of("Portátil"), names(query("portatil", null, null, null)));
        assertEquals(List.of("Café"), names(query("sku-caf", null, null, null)));
        // Category label, without the accent.
        assertEquals(4, names(query("tecnologia", null, null, null)).size());
        assertEquals(4, names(query("technology", null, null, null)).size());
        // LIKE wildcards are literal.
        assertEquals(List.of("Sin control 100%"), names(query("0%", null, null, null)));
        assertEquals(List.of(), names(query("_", null, null, null)));
    }

    @Test
    void codeMatchesTheWholeBarcodeOrSku() {
        seed();
        var coffee = list(query("sku-caf", null, null, null)).items().getFirst().getId();
        jdbc.update("UPDATE products SET barcode = 'ABC-746002' WHERE id = ?", coffee);
        // Repeated, as it could be before a barcode had to be of one item.
        jdbc.update("UPDATE products SET barcode = '746001' WHERE name IN ('cartucho', 'Papel', 'Portátil')");
        assertEquals(List.of("Café"), names(code("abc-746002")));
        assertEquals(List.of("Café"), names(code("sku-caf")));
        assertEquals(List.of("cartucho", "Papel", "Portátil"), names(code("746001")));
        assertEquals(List.of(), names(code("74600")));
        assertEquals(List.of(), names(code("%")));
        // The text search does accept a part.
        assertEquals(List.of("Café"), names(query("746002", null, null, null)));
    }

    // === Other units and their barcodes ===

    @Test
    void theCodeOfABoxFindsItsProduct() {
        var water = service.create(withBarcode(tracked(10, "Agua", "AGU", "0", "1"), "7460").withUnits(List.of(
            holding(10, ProductUnit.BOX, "24", "7460-C"), holding(10, ProductUnit.PACKAGE, "6", null))), ACTOR);
        service.create(tracked(10, "Jugo", "JUG", "0", "1"), ACTOR);
        service.create(withBarcode(tracked(20, "De otra empresa", "AGU", "0", "1"), "7460").withUnits(List.of(
            holding(20, ProductUnit.BOX, "12", "7460-C"))), ACTOR);

        assertEquals(List.of("Agua"), names(code("7460-c")));
        assertEquals(List.of("Agua"), names(code("7460")));
        assertEquals(List.of("Agua"), names(query("60-c", null, null, null)));
        // From the smallest to the largest.
        assertEquals(List.of(holding(10, ProductUnit.PACKAGE, "6", null), holding(10, ProductUnit.BOX, "24", "7460-C")),
            service.get(10, water.getId()).getUnits());
    }

    @Test
    void aBarcodeBelongsToOneProductOfTheCompany() {
        var water = service.create(withBarcode(tracked(10, "Agua", "AGU", "0", "1"), "7460").withUnits(List.of(
            holding(10, ProductUnit.BOX, "24", "7460-C"))), ACTOR);
        assertInvalid("barcode: barcodeTaken; units[0].barcode: barcodeTaken",
            () -> service.create(withBarcode(tracked(10, "Jugo", "JUG", "0", "1"), "7460-c").withUnits(List.of(
                holding(10, ProductUnit.BOX, "12", "7460"))), ACTOR));
        var juice = service.create(tracked(10, "Jugo", "JUG", "0", "1"), ACTOR);
        assertInvalid("barcode: barcodeTaken", () -> service.update(new UpdateProductCommand(juice.getId(),
            juice.getVersion(), withBarcode(tracked(10, "Jugo", "JUG", null, "1"), "7460-C")), ACTOR));
        // Its own do not count, even if they change places.
        service.update(new UpdateProductCommand(water.getId(), water.getVersion(), withBarcode(tracked(10, "Agua", "AGU", null, "1"), "7460-C")
            .withUnits(List.of(holding(10, ProductUnit.BOX, "24", "7460")))), ACTOR);
    }

    @Test
    void oneThatWasRepeatedBeforeTheRuleCanStillBeEdited() {
        var water = service.create(tracked(10, "Agua", "AGU", "0", "1"), ACTOR);
        service.create(withBarcode(tracked(10, "Jugo", "JUG", "0", "1"), "7460"), ACTOR);
        jdbc.update("UPDATE products SET barcode = '7460' WHERE id = ?", water.getId());
        var edited = service.update(new UpdateProductCommand(water.getId(), water.getVersion(),
            withBarcode(tracked(10, "Agua fría", "AGU", null, "1"), "7460")), ACTOR);
        assertEquals("Agua fría", edited.getName());
    }

    @Test
    void savingTheSameUnitsDoesNotRaiseTheVersion() {
        var values = tracked(10, "Agua", "AGU", null, "1");
        var water = service.create(values.withUnits(List.of(holding(10, ProductUnit.BOX, "24", null),
            holding(10, ProductUnit.PACKAGE, "6", null))), ACTOR);
        var same = service.update(new UpdateProductCommand(water.getId(), water.getVersion(), values.withUnits(List.of(
            holding(10, ProductUnit.PACKAGE, "6.0", null), holding(10, ProductUnit.BOX, "24", null)))), ACTOR);
        assertEquals(water.getVersion(), same.getVersion());
        var changed = service.update(new UpdateProductCommand(water.getId(), water.getVersion(),
            values.withUnits(List.of(holding(10, ProductUnit.BOX, "12", null)))), ACTOR);
        assertEquals(water.getVersion() + 1, changed.getVersion());
        assertEquals(List.of(holding(10, ProductUnit.BOX, "12", null)), service.get(10, water.getId()).getUnits());
    }

    @Test
    void anImportSaysTheRowWhoseBarcodeIsTaken() {
        service.create(withBarcode(tracked(10, "Agua", "AGU", "0", "1"), "7460"), ACTOR);
        var rows = List.of(withBarcode(tracked(10, "Agua", "AGU", "0", "1"), "7460"), withBarcode(tracked(10, "Jugo", "JUG", "0", "1"), "7461"),
            withBarcode(tracked(10, "Té", "TE", "0", "1"), "7461"), withBarcode(tracked(10, "Café", "CAF", "0", "1"), "7460"));
        for (boolean validateOnly : new boolean[] {true, false}) {
            assertInvalid("rows[2].barcode: barcodeTaken; rows[3].barcode: barcodeTaken",
                () -> service.importAll(10, rows, ACTOR, validateOnly));
        }
        assertEquals(1, service.importAll(10, rows.subList(0, 2), ACTOR, false).newCount());
    }

    @Test
    void stockFilterMatchesTheDomainRule() {
        seed();
        var all = list(query("", null, null, null)).items();
        for (StockStatus status : StockStatus.values()) {
            var expected = all.stream().filter(product -> product.getStockStatus() == status).map(Product::getName)
                .toList();
            assertEquals(1, expected.size(), status.name());
            assertEquals(expected, names(query("", null, status, null)), status.name());
        }
    }

    @Test
    void summaryCountsTheWholeCompany() {
        assertEquals(new ProductSummary(0, 0, 0, 0), service.getSummary(10));
        seed();
        assertEquals(new ProductSummary(6, 5, 1, 3), service.getSummary(10));
        assertEquals(new ProductSummary(1, 1, 0, 1), service.getSummary(20));
    }

    /** Only with units: without them, the cost of the record is enough. */
    @Test
    void listsWhatHasStockWorthNothing() {
        service.create(withCost(tracked(10, "Regalo", "REG", "5", "1"), "0.00"), ACTOR);
        service.create(withCost(tracked(10, "Agotado", "AGO", "0", "1"), "0.00"), ACTOR);
        service.create(withCost(tracked(20, "Regalo", "REG", "5", "1"), "0.00"), ACTOR);
        service.create(tracked(10, "Café", "CAF", "5", "1"), ACTOR);
        service.create(service(10, "Consultoría", null), ACTOR);
        assertEquals(List.of("Regalo"), names(new ProductQuery(10, 0, 20, "", "", null, null, null, ProductSort.NAME_ASC, true)));
    }

    @Test
    void paginatesNewestFirst() {
        seed();
        var page = list(new ProductQuery(10, 1, 4, "", "", null, null, null, ProductSort.CREATED_AT_DESC, false));
        assertEquals(6, page.totalElements());
        assertEquals(2, page.totalPages());
        assertEquals(List.of("cartucho", "Café"), page.items().stream().map(Product::getName).toList());
    }

    /** Company 10: one available, low, out of stock and at the minimum, plus a service and a product without tracking. */
    private void seed() {
        service.create(tracked(10, "Café", "SKU-CAF", "120", "20"), ACTOR);
        service.create(tracked(10, "cartucho", null, "3", "5"), ACTOR);
        service.create(tracked(10, "Portátil", null, "0", "2"), ACTOR);
        var paper = service.create(tracked(10, "Papel", "PAP", "5", "5"), ACTOR);
        service.create(service(10, "Consultoría fiscal", null), ACTOR);
        service.create(untracked(10, "Sin control 100%", null), ACTOR);
        service.create(tracked(20, "Café", "SKU-CAF", "0", null), ACTOR);
        jdbc.update("UPDATE products SET status = 'INACTIVE' WHERE id = ?", paper.getId());
    }

    private static ProductQuery query(String text, ProductType type, StockStatus stock, ProductStatus status) {
        return new ProductQuery(10, 0, 20, text, "", type, stock, status, ProductSort.NAME_ASC, false);
    }

    private static ProductQuery code(String code) {
        return new ProductQuery(10, 0, 20, "", code, null, null, null, ProductSort.NAME_ASC, false);
    }

    private List<String> names(ProductQuery query) {
        return list(query).items().stream().map(Product::getName).toList();
    }

    private PageResult<Product> list(ProductQuery query) {
        return service.list(query, (product, variants) -> product);
    }

    private static UpdateProductCommand update(Product product, long version, CreateProductCommand values) {
        return new UpdateProductCommand(product.getId(), version, values);
    }

    private void assertRejected(String change, UUID id) {
        assertThrows(Exception.class, () -> jdbc.update("UPDATE products SET " + change + " WHERE id = ?", id), change);
    }

    private static void assertInvalid(String details, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(details, exception.getMessage());
    }

    private static void assertConflict(String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        assertEquals(message, exception.getMessage());
    }
}
