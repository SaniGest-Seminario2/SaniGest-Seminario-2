package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand.Line;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.exceptions.StockAdjustmentErrors;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockAdjustmentServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private ProductService products;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private JdbcTemplate jdbc;

    private UUID ink;
    private UUID paper;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, products, product_sku_counters, processed_stock_movements, stock_movements,"
            + " stock_reservations, stock_adjustments, stock_adjustment_lines, stock_adjustment_sequences CASCADE");
        ink = products.create(tracked(10, "Tinta", "TIN-1", "3", "1"), ACTOR).getId();
        paper = products.create(tracked(10, "Papel", "PAP-1", "50", "1"), ACTOR).getId();
    }

    @AfterEach
    void theTotalIsTheSumOfTheWarehouses() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    /** The count is of one warehouse; the history keeps the product's total. */
    @Test
    void aCountDoesNotChangeOtherWarehouses() {
        UUID other = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        StockChecks.enter(jdbc, ink, other, "15");

        count(UUID.randomUUID(), line(ink, "3", "2"));

        assertStock(ink, "17");
        assertEquals(0, StockChecks.onHand(jdbc, ink, other).compareTo(dec("15")));
        var movement = movements.listHistory(new StockMovementQuery(10, ink, 0, 20)).items().getFirst();
        assertEquals(0, movement.quantity().compareTo(dec("-1")));
        assertEquals(0, movement.stockAfter().compareTo(dec("17")));
    }

    @Test
    void aCountChangesOnlyWhatDiffersAndKeepsEverythingCounted() {
        var result = count(UUID.randomUUID(), line(ink, "3", "2.5"), line(paper, "50", "50"));

        assertEquals("AJU-000001", result.number());
        assertEquals(2, result.counted());
        assertEquals(1, result.changed());
        assertStock(ink, "2.5");
        assertEquals(1, products.get(10, ink).getVersion());
        assertEquals(0, products.get(10, paper).getVersion());
        assertEquals(2, rows("stock_adjustment_lines"));
        assertEquals(ACTOR, jdbc.queryForObject("SELECT created_by FROM stock_adjustments", UUID.class));

        var movement = movements.listHistory(new StockMovementQuery(10, ink, 0, 20)).items().getFirst();
        assertEquals(StockMovementKind.ADJUSTMENT, movement.kind());
        assertEquals(0, movement.quantity().compareTo(dec("-0.5")));
        assertEquals(0, movement.stockAfter().compareTo(dec("2.5")));
        assertEquals("AJU-000001", movement.documentNumber());
        assertEquals(StockAdjustmentReason.COUNT, movement.reason());
        assertEquals("Pasillo 1", movement.notes());
        assertEquals(1, movements.listHistory(new StockMovementQuery(10, paper, 0, 20)).totalElements());
    }

    @Test
    void rejectsTheWholeCountWhenOneProductMovedMeanwhile() {
        var exception = assertThrows(ServiceException.class,
            () -> count(UUID.randomUUID(), line(paper, "50", "40"), line(ink, "4", "2")));
        assertEquals("lines[1].countedStock: stockChanged(stock=3)", exception.getMessage());
        assertStock(paper, "50");
        assertEquals(0, rows("stock_adjustments"));
        assertEquals("AJU-000001", count(UUID.randomUUID(), line(ink, "3", "2")).number()); // the failed one did not spend a number
    }

    /** What was sold in an invoice whose movement has not arrived yet would be deducted twice. */
    @Test
    void waitsForInvoicesInProgress() {
        UUID invoice = UUID.randomUUID();
        reservations.reserve(new StockReservation(10, null, invoice, Map.of(ink, dec("1"))), false);
        var exception = assertThrows(ServiceException.class, () -> count(UUID.randomUUID(), line(ink, "3", "2")));
        assertEquals("lines[0].countedStock: " + StockAdjustmentErrors.PENDING_SALE, exception.getMessage());

        reservations.release(10, invoice);
        count(UUID.randomUUID(), line(ink, "3", "2"));
        assertStock(ink, "2");
    }

    @Test
    void rejectsUntrackedAndForeignProducts() {
        UUID untracked = products.create(untracked(10, "Folleto", "FOL-1"), ACTOR).getId();
        UUID foreign = products.create(tracked(20, "Tinta", "TIN-1", "3", "1"), ACTOR).getId();
        for (UUID id : List.of(untracked, foreign, UUID.randomUUID())) {
            var exception = assertThrows(ServiceException.class, () -> count(UUID.randomUUID(), line(id, "3", "2")));
            assertEquals("lines[0].countedStock: " + StockAdjustmentErrors.NOT_TRACKED, exception.getMessage());
        }
        assertStock(foreign, "3", 20);
    }

    @Test
    void simultaneousRetriesWithTheSameKeyAdjustOnce() throws Exception {
        UUID key = UUID.randomUUID();
        Callable<StockAdjustment> attempt = () -> count(key, line(ink, "3", "1"), line(paper, "50", "50"));
        try (var pool = Executors.newFixedThreadPool(5)) {
            var results = new HashSet<StockAdjustment>();
            for (var future : pool.invokeAll(java.util.Collections.nCopies(5, attempt))) results.add(future.get());
            assertEquals(1, results.size());
        }
        assertStock(ink, "1");
        assertEquals(1, rows("stock_adjustments"));
    }

    private StockAdjustment count(UUID key, Line... lines) {
        return adjustments.adjust(new AdjustStockCommand(10, null, key, StockAdjustmentReason.COUNT, "Pasillo 1", List.of(lines)), ACTOR);
    }

    private static Line line(UUID product, String expected, String counted) {
        return new Line(product, dec(expected), dec(counted));
    }

    private void assertStock(UUID product, String expected) {
        assertStock(product, expected, 10);
    }

    private void assertStock(UUID product, String expected, long companyId) {
        assertEquals(0, products.get(companyId, product).getCurrentStock().compareTo(dec(expected)));
    }

    private int rows(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
