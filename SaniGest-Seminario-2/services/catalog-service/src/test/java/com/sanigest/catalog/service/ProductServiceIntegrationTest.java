package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.ImportResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.StockStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Persistencia y consultas reales en PostgreSQL con el esquema de Hibernate más db/products.sql. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class ProductServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private ProductService service;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.sanigest.catalog.messaging.ProductCostBackfill backfill;

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE products, product_sku_counters, stock_movements, outbox_events");
    }

    // === Costo hacia Analytics ===

    /** Existencia inicial y costo de cada evento, en orden. */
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
            withCost(tracked(10, "Tinta negra", "TIN-1", null, "5"), "850.00")));
        assertEquals(1, costs().size());
        service.update(new UpdateProductCommand(product.getId(), renamed.getVersion(),
            withCost(tracked(10, "Tinta negra", "TIN-1", null, "5"), "900.50")));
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

    // === Alta ===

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
    void importSkipsExistingProductsSoRepeatingItNeverDuplicates() {
        service.create(untracked(10, "Papel", "PAP-1"), ACTOR);
        service.create(untracked(20, "Tinta", "TIN-1"), ACTOR);
        var rows = List.of(tracked(10, "Tinta", "TIN-1", "3", "5"), untracked(10, "Otro nombre", "pap-1"),
            untracked(10, "PAPEL", null), service(10, "Consultoría", null));

        var check = service.importAll(10, rows, ACTOR, true);
        assertEquals(new ImportResult(2, List.of(1, 2)), check);
        assertEquals(1, service.summary(10).total());

        assertEquals(check, service.importAll(10, rows, ACTOR, false));
        assertEquals(new ImportResult(0, List.of(0, 1, 2, 3)), service.importAll(10, rows, ACTOR, false));
        assertEquals(3, service.summary(10).total());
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
            List<Future<String>> results = IntStream.range(0, count).mapToObj(i -> pool.submit(() -> {
                start.await();
                return service.create(untracked(10, "P" + i, null), ACTOR).getSku();
            })).toList();
            for (var result : results) skus.add(result.get());
        }
        assertEquals(count, skus.size());
        assertTrue(skus.contains("PRO-008"), skus.toString());
    }

    @Test
    void skuIsUniquePerCompanyIgnoringCase() {
        service.create(untracked(10, "A", "abc-1"), ACTOR);
        assertConflict(ProductService.DUPLICATE_SKU, () -> service.create(untracked(10, "B", "ABC-1"), ACTOR));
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
            } catch (ServiceException e) {
                assertEquals(ProductService.DUPLICATE_SKU, e.getMessage());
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
        for (String change : List.of("current_stock = NULL", "current_stock = -1", "max_stock = 4")) {
            assertRejected(change, tracked);
        }
    }

    // === Edición ===

    @Test
    void updateReplacesEditableFieldsKeepsStockAndIncrementsTheVersion() {
        var created = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        var updated = service.update(update(created, 0, tracked(10, "Tinta negra", "tin-1", null, "2")));

        var stored = service.get(10, created.getId());
        assertEquals("Tinta negra", stored.getName());
        assertEquals("tin-1", stored.getSku());
        assertEquals(0, stored.getCurrentStock().compareTo(dec("3")));
        assertEquals(StockStatus.AVAILABLE, stored.getStockStatus());
        assertEquals(1, stored.getVersion());
        assertEquals(created.getCreatedAt(), stored.getCreatedAt());
        // Lo que devuelve el PUT es lo mismo que leerá el GET siguiente.
        assertEquals(stored.getVersion(), updated.getVersion());
        assertEquals(stored.getUpdatedAt(), updated.getUpdatedAt());
    }

    /** Los decimales se leen con 4 posiciones y llegan sin ceros: la escala no cuenta como cambio. */
    @Test
    void savingWithoutChangesKeepsTheVersion() {
        var created = service.create(tracked(10, "Tinta", "TIN-1", "3", "5"), ACTOR);
        var same = service.update(update(created, 0, tracked(10, "Tinta", "TIN-1", null, "5")));
        assertEquals(0, same.getVersion());
        assertEquals(created.getUpdatedAt(), same.getUpdatedAt());
    }

    @Test
    void trackingStartsAtZeroAndStopsOnlyWithoutStock() {
        var plain = service.create(untracked(10, "A", "A"), ACTOR);
        var started = service.update(update(plain, 0, tracked(10, "A", "A", null, "5")));
        assertEquals(0, started.getCurrentStock().signum());
        assertEquals(StockStatus.OUT_OF_STOCK, started.getStockStatus());
        assertNull(service.update(update(plain, 1, untracked(10, "A", "A"))).getCurrentStock());

        var stocked = service.create(tracked(10, "B", "B", "1", null), ACTOR);
        var e = assertThrows(ServiceException.class, () -> service.update(update(stocked, 0, untracked(10, "B", "B"))));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        e = assertThrows(ServiceException.class, () -> service.update(update(plain, 2, service(10, "A", "A"))));
        assertEquals("type: No se puede cambiar el tipo de artículo", e.getMessage());
    }

    @Test
    void staleVersionDuplicateSkuAndOtherCompanyAreRejected() {
        service.create(untracked(10, "A", "A"), ACTOR);
        var b = service.create(untracked(10, "B", "B"), ACTOR);
        assertConflict(ProductService.DUPLICATE_SKU, () -> service.update(update(b, 0, untracked(10, "B", "a"))));
        service.update(update(b, 0, untracked(10, "B2", "B")));
        assertConflict(ProductService.VERSION_CONFLICT, () -> service.update(update(b, 0, untracked(10, "B3", "B"))));

        for (Executable action : List.<Executable>of(() -> service.get(20, b.getId()),
                () -> service.update(update(b, 1, untracked(20, "B", "B"))), () -> service.get(10, UUID.randomUUID()))) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, action).getCode());
        }
        assertEquals("B2", service.get(10, b.getId()).getName());
    }

    @Test
    void updateWithoutSkuGeneratesOne() {
        var created = service.create(untracked(10, "A", "A"), ACTOR);
        assertEquals("PRO-001", service.update(update(created, 0, untracked(10, "A", null))).getSku());
    }

    // === Listado y resumen ===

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
        // Etiqueta de la categoría, sin tilde.
        assertEquals(4, names(query("tecnologia", null, null, null)).size());
        // Los comodines de LIKE son literales.
        assertEquals(List.of("Sin control 100%"), names(query("0%", null, null, null)));
        assertEquals(List.of(), names(query("_", null, null, null)));
    }

    @Test
    void codeMatchesTheWholeBarcodeOrSku() {
        seed();
        var coffee = service.list(query("sku-caf", null, null, null), Product::getId).items().getFirst();
        jdbc.update("UPDATE products SET barcode = 'ABC-746002' WHERE id = ?", coffee);
        assertEquals(List.of("Café"), names(code("abc-746002")));
        assertEquals(List.of("Café"), names(code("sku-caf")));
        // El código de barras no es único.
        assertEquals(List.of("cartucho", "Papel", "Portátil"), names(code("746001")));
        assertEquals(List.of(), names(code("74600")));
        assertEquals(List.of(), names(code("%")));
        // La búsqueda por texto sí admite una parte.
        assertEquals(List.of("Café"), names(query("746002", null, null, null)));
    }

    @Test
    void stockFilterMatchesTheDomainRule() {
        seed();
        var all = service.list(query("", null, null, null), p -> p).items();
        for (StockStatus status : StockStatus.values()) {
            var expected = all.stream().filter(p -> p.getStockStatus() == status).map(Product::getName).toList();
            assertEquals(1, expected.size(), status.name());
            assertEquals(expected, names(query("", null, status, null)), status.name());
        }
    }

    @Test
    void summaryCountsTheWholeCompany() {
        assertEquals(new ProductSummary(0, 0, 0, 0), service.summary(10));
        seed();
        assertEquals(new ProductSummary(6, 5, 1, 3), service.summary(10));
        assertEquals(new ProductSummary(1, 1, 0, 1), service.summary(20));
    }

    @Test
    void paginatesNewestFirst() {
        seed();
        var page = service.list(new ProductQuery(10, 1, 4, "", "", null, null, null, ProductSort.CREATED_AT_DESC),
            Product::getName);
        assertEquals(6, page.totalElements());
        assertEquals(2, page.totalPages());
        assertEquals(List.of("cartucho", "Café"), page.items());
    }

    /** Empresa 10: uno disponible, bajo, agotado y en el mínimo, más un servicio y un producto sin control. */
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
        return new ProductQuery(10, 0, 20, text, "", type, stock, status, ProductSort.NAME_ASC);
    }

    private static ProductQuery code(String code) {
        return new ProductQuery(10, 0, 20, "", code, null, null, null, ProductSort.NAME_ASC);
    }

    private List<String> names(ProductQuery query) {
        return service.list(query, Product::getName).items();
    }

    private static UpdateProductCommand update(Product product, long version, CreateProductCommand values) {
        return new UpdateProductCommand(product.getId(), version, values);
    }

    private void assertRejected(String change, UUID id) {
        assertThrows(Exception.class, () -> jdbc.update("UPDATE products SET " + change + " WHERE id = ?", id), change);
    }

    private static void assertConflict(String message, Executable action) {
        var e = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.ALREADY_EXISTS, e.getCode());
        assertEquals(message, e.getMessage());
    }
}
