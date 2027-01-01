package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.exceptions.WarehouseErrors;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class WarehouseServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private ProductService products;
    @Autowired private WarehouseService warehouses;
    @Autowired private StockLevelService levels;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private JdbcTemplate jdbc;

    private UUID laptop;
    private Warehouse mainWarehouse;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, products, product_sku_counters, processed_stock_movements, stock_movements,"
            + " stock_reservations, stock_adjustments, stock_adjustment_lines, stock_adjustment_sequences CASCADE");
        laptop = products.create(tracked(10, "Laptop", "LAP-1", "30", "5"), ACTOR).getId();
        mainWarehouse = warehouses.list(10).getFirst();
    }

    @AfterEach
    void theTotalIsTheSumOfTheWarehouses() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    /** Golden case "Stock by warehouse". */
    @Test
    void aSaleOnlyTakesFromItsWarehouse() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        count(branchWarehouse.id(), "0", "15");
        assertStock("30", branchWarehouse, "15", "45");

        var sale = move(SourceType.SALES_INVOICE, Direction.OUT, "3", mainWarehouse.id());
        assertTrue(reserve(sale.eventId(), mainWarehouse.id(), "3").isEmpty());
        movements.apply(sale);
        assertStock("27", branchWarehouse, "15", "42");

        // It returns to where it left, and the history keeps the warehouse and the total.
        movements.apply(move(SourceType.SALES_INVOICE, Direction.IN, "1", branchWarehouse.id()));
        assertStock("27", branchWarehouse, "16", "43");
        var last = movements.listHistory(new StockMovementQuery(10, laptop, 0, 20)).items().getFirst();
        assertEquals(branchWarehouse.id(), last.warehouseId());
        assertEquals(0, last.stockAfter().compareTo(dec("43")));
    }

    @Test
    void sellingFromAWarehouseWithoutStockIsNotPossibleEvenIfAnotherHasIt() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        assertEquals(0, reserve(UUID.randomUUID(), branchWarehouse.id(), "1").get(laptop).signum());
        assertTrue(reserve(UUID.randomUUID(), null, "30").isEmpty()); // none: the default one
    }

    @Test
    void twoSimultaneousSalesOfTheLastUnitOfAWarehouse() throws Exception {
        var branchWarehouse = create("ALM-02", "Sucursal");
        count(branchWarehouse.id(), "0", "1");
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = List.<Future<Boolean>>of(
                pool.submit(() -> { start.await(); return reserve(UUID.randomUUID(), branchWarehouse.id(), "1")
                    .isEmpty(); }),
                pool.submit(() -> { start.await(); return reserve(UUID.randomUUID(), branchWarehouse.id(), "1")
                    .isEmpty(); }));
            start.countDown();
            assertNotEquals(results.get(0).get(), results.get(1).get());
        }
    }

    /** Only the company that allows it owes units; what comes in later covers them. */
    @Test
    void stockGoesBelowZeroOnlyIfTheCompanyAllowsIt() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        var sale = move(SourceType.SALES_INVOICE, Direction.OUT, "5", branchWarehouse.id());
        assertFalse(reserve(sale.eventId(), branchWarehouse.id(), "5").isEmpty());
        assertTrue(reservations.reserve(new StockReservation(10, branchWarehouse.id(), sale.eventId(),
            Map.of(laptop, dec("5"))), true)
            .isEmpty());
        movements.apply(sale.allowingNegative(true));
        assertStock("30", branchWarehouse, "-5", "25");
        assertEquals(StockStatus.OUT_OF_STOCK, level(branchWarehouse.id()).status());
        assertEquals(0, level(branchWarehouse.id()).available().signum());
        assertEquals(List.of("LAP-1 -5 0 OUT_OF_STOCK"), show(null, "", StockStatus.OUT_OF_STOCK));
        assertTrue(show(null, "", StockStatus.LOW).isEmpty());

        // Without the permission, what goes out neither lowers it further nor forgives what is owed.
        movements.apply(move(SourceType.PURCHASE, Direction.OUT, "1", branchWarehouse.id()));
        assertStock("30", branchWarehouse, "-5", "25");
        movements.apply(move(SourceType.PURCHASE, Direction.IN, "3", branchWarehouse.id()));
        assertStock("30", branchWarehouse, "-2", "28");
        count(branchWarehouse.id(), "-2", "4");
        assertStock("30", branchWarehouse, "4", "34");
    }

    /** A warehouse that owes what another has adds up to zero, and there are still units to look after. */
    @Test
    void trackingCannotStopWhileAWarehouseHasUnits() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        movements.apply(move(SourceType.SALES_INVOICE, Direction.OUT, "30", branchWarehouse.id())
            .allowingNegative(true));
        assertStock("30", branchWarehouse, "-30", "0");
        var current = products.get(10, laptop);
        var exception = assertThrows(ServiceException.class, () -> products.update(new UpdateProductCommand(
            laptop, current.getVersion(), untracked(10, "Laptop", "LAP-1")), ACTOR));
        assertTrue(exception.getMessage().startsWith("trackInventory: "), exception.getMessage());
    }

    /** An event from before there were several warehouses carries none. */
    @Test
    void aMovementWithoutWarehouseGoesToTheDefaultOne() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        movements.apply(move(SourceType.PURCHASE, Direction.IN, "2", null));
        assertEquals(0, StockChecks.onHand(jdbc, laptop, mainWarehouse.id()).compareTo(dec("32")));

        save(branchWarehouse, branchWarehouse.code(), branchWarehouse.name(), true, true);
        movements.apply(move(SourceType.PURCHASE, Direction.IN, "4", null));
        assertStock("32", branchWarehouse, "4", "36");
    }

    @Test
    void anotherCompanysWarehouseIsNeverUsed() {
        products.create(tracked(20, "Laptop", "LAP-1", "30", "5"), ACTOR);
        UUID foreign = warehouses.list(20).getFirst().id();

        assertRejected(WarehouseErrors.FOREIGN, () -> warehouses.get(10, foreign));
        assertEquals(warehouses.list(10).getFirst(), warehouses.get(10, null));
        assertRejected(WarehouseErrors.FOREIGN, () -> reserve(UUID.randomUUID(), foreign, "1"));
        assertRejected(WarehouseErrors.FOREIGN, () -> count(foreign, "0", "1"));
        assertRejected(WarehouseErrors.FOREIGN, () -> levels.listStockLevels(query(foreign, "", null)));
        assertRejected(WarehouseErrors.FOREIGN, () -> levels.update(settings("1", null, null), foreign, 0, ACTOR));
        var exception = assertThrows(ServiceException.class,
            () -> warehouses.update(foreign, values("X", "X", true, false), 0, ACTOR));
        assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
        assertThrows(DataIntegrityViolationException.class,
            () -> movements.apply(move(SourceType.PURCHASE, Direction.IN, "1", foreign)));
        assertEquals(0, products.get(10, laptop).getCurrentStock().compareTo(dec("30")));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM processed_stock_movements", Integer.class));
    }

    @Test
    void theDefaultWarehouseMovesButIsNeverMissing() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        assertNull(mainWarehouse.name());
        assertRejected("isDefault: warehouseDefaultRequired", () -> save(mainWarehouse, "ALM-01", null, true, false));
        assertRejected("active: warehouseDefaultInactive", () -> save(mainWarehouse, "ALM-01", null, false, true));

        save(branchWarehouse, "ALM-02", "Sucursal", true, true);
        assertEquals(List.of(branchWarehouse.id(), mainWarehouse.id()),
            warehouses.list(10).stream().map(Warehouse::id).toList());
        assertEquals(1, warehouses.list(10).stream().filter(Warehouse::isDefault).count());
        var stale = assertThrows(ServiceException.class, () -> save(mainWarehouse, "ALM-01", null, true, false));
        assertEquals(ErrorCode.ALREADY_EXISTS, stale.getCode());
    }

    @Test
    void aWarehouseInUseCannotBeDeactivated() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        count(branchWarehouse.id(), "0", "2");
        String inUse = "active: warehouseInUse";
        assertRejected(inUse, () -> save(branchWarehouse, "ALM-02", "Sucursal", false, false));

        UUID invoice = UUID.randomUUID();
        reserve(invoice, branchWarehouse.id(), "2");
        movements.apply(move(SourceType.PURCHASE, Direction.OUT, "2", branchWarehouse.id()));
        assertRejected(inUse, () -> save(branchWarehouse, "ALM-02", "Sucursal", false, false));

        reservations.release(10, invoice);
        assertFalse(save(branchWarehouse, "ALM-02", "Sucursal", false, false).active());
        assertRejected(WarehouseErrors.INACTIVE, () -> reserve(UUID.randomUUID(), branchWarehouse.id(), "1"));
        assertRejected(WarehouseErrors.INACTIVE, () -> count(branchWarehouse.id(), "0", "1"));
    }

    @Test
    void codeAndNameAreUniqueInTheCompany() {
        create("ALM-02", "Sucursal");
        assertRejected(WarehouseErrors.DUPLICATE_CODE, () -> create("alm-01", "Otro"));
        assertRejected(WarehouseErrors.DUPLICATE_NAME, () -> create("ALM-03", "SUCURSAL"));
        warehouses.create(new SaveWarehouseCommand(20, "ALM-02", "Sucursal", null, true, false), ACTOR);
        assertEquals(2, warehouses.list(20).size());
        var renamed = save(mainWarehouse, "ALM-01", "Central", true, true);
        assertRejected("name: required", () -> save(renamed, "ALM-01", null, true, true));
    }

    @Test
    void levelsShowWhatIsAvailableAndFilter() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        count(branchWarehouse.id(), "0", "2");
        products.create(tracked(10, "Tóner", "TON-1", "0", "1"), ACTOR);
        products.create(untracked(10, "Folleto", "FOL-1"), ACTOR);
        products.create(tracked(20, "Laptop", "LAP-1", "9", "1"), ACTOR);
        reserve(UUID.randomUUID(), mainWarehouse.id(), "4");
        reserve(UUID.randomUUID(), branchWarehouse.id(), "1");
        jdbc.update("UPDATE stock_reservations SET expires_at = now() - interval '1 second' WHERE warehouse_id = ?",
            branchWarehouse.id());

        assertEquals(List.of("LAP-1 30 26 AVAILABLE", "LAP-1 2 2 AVAILABLE", "TON-1 0 0 OUT_OF_STOCK"), show(null, "", null));
        assertEquals(List.of("LAP-1 2 2 AVAILABLE"), show(branchWarehouse.id(), "", null));
        assertEquals(List.of("TON-1 0 0 OUT_OF_STOCK"), show(null, "toner", null));
        assertEquals(List.of(), show(null, "%", null));
        for (StockStatus status : StockStatus.values()) {
            var expected = levels.listStockLevels(query(null, "", null)).items().stream()
                .filter(stockLevel -> stockLevel.status() == status).toList();
            assertEquals(expected, levels.listStockLevels(query(null, "", status)).items(), status.name());
        }
        assertEquals(List.of(mainWarehouse.id(), branchWarehouse.id()),
            levels.listStockLevels(new StockLevelQuery(10, null, laptop, "", null, false, 0, 20)).items()
            .stream().map(StockLevel::warehouseId).toList());
        assertTrue(levels.listStockLevels(new StockLevelQuery(20, null, laptop, "", null, false, 0, 20)).items()
            .isEmpty());
        var page = levels.listStockLevels(new StockLevelQuery(10, null, null, "", null, false, 1, 2));
        assertEquals(1, page.items().size());
        assertEquals(3, page.totalElements());
        assertEquals(2, page.totalPages());
    }

    /** To count in a warehouse what has never been there. */
    @Test
    void allProductsAddsWhatHasNeverBeenInTheWarehouse() {
        var branchWarehouse = create("ALM-02", "Sucursal");
        products.create(untracked(10, "Servicio", "SRV-1"), ACTOR);
        assertTrue(show(branchWarehouse.id(), "", null).isEmpty());
        var all = levels.listStockLevels(new StockLevelQuery(10, branchWarehouse.id(), laptop, "",
            StockStatus.OUT_OF_STOCK, true, 0, 20));
        assertEquals(1, all.totalElements());
        var row = all.items().getFirst();
        assertEquals(List.of(laptop, branchWarehouse.id(), 0L),
            List.of(row.productId(), row.warehouseId(), row.version()));
        assertEquals(0, row.onHand().signum());
        assertEquals(StockStatus.OUT_OF_STOCK, row.status());

        // Untracked ones do not appear, nor inactive warehouses the product has never been in.
        assertEquals(0, levels.listStockLevels(new StockLevelQuery(10, branchWarehouse.id(), null, "Servicio", null,
            true, 0, 20)).totalElements());
        warehouses.update(branchWarehouse.id(), new SaveWarehouseCommand(10, "ALM-02", "Sucursal", null, false, false),
            branchWarehouse.version(), ACTOR);
        assertEquals(0, levels.listStockLevels(new StockLevelQuery(10, branchWarehouse.id(), null, "", null, true, 0,
            20)).totalElements());
    }

    /** With one warehouse, its limits are those of the product's record. With two, each one has its own. */
    @Test
    void limitsAreSharedWithTheRecordOnlyWhileThereIsOneWarehouse() {
        var updated = levels.update(settings("8", "90", "Pasillo 9"), mainWarehouse.id(), 0, ACTOR);
        assertEquals(1, updated.version());
        var record = products.get(10, laptop);
        assertEquals("8.0000 90.0000 Pasillo 9", record.getMinStock() + " " + record.getMaxStock() + " " + record.getLocation());
        assertEquals(ErrorCode.ALREADY_EXISTS,
            assertThrows(ServiceException.class, () -> levels.update(settings("9", null, null), mainWarehouse.id(), 0, ACTOR))
            .getCode());

        products.update(new UpdateProductCommand(laptop, record.getVersion(),
            tracked(10, "Laptop", "LAP-1", null, "6")), ACTOR);
        assertEquals("6.0000", level(mainWarehouse.id()).minStock().toString());

        var branchWarehouse = create("ALM-02", "Sucursal");
        assertEquals(1, levels.update(settings("2", null, null), branchWarehouse.id(), 0, ACTOR).version());
        assertEquals("6.0000", products.get(10, laptop).getMinStock().toString());
        long version = products.get(10, laptop).getVersion();
        products.update(new UpdateProductCommand(laptop, version,
            tracked(10, "Laptop", "LAP-1", null, "20")), ACTOR);
        assertEquals("6.0000", level(mainWarehouse.id()).minStock().toString());
    }

    /** A sale while the limits are being edited does not reject the edit. */
    @Test
    void stockDoesNotChangeTheVersionOfTheLimits() {
        long version = level(mainWarehouse.id()).version();
        movements.apply(move(SourceType.SALES_INVOICE, Direction.OUT, "1", mainWarehouse.id()));
        assertEquals(version, level(mainWarehouse.id()).version());
    }

    private Warehouse create(String code, String name) {
        return warehouses.create(values(code, name, true, false), ACTOR);
    }

    private Warehouse save(Warehouse current, String code, String name, boolean active, boolean isDefault) {
        return warehouses.update(current.id(), values(code, name, active, isDefault), current.version(), ACTOR);
    }

    private static SaveWarehouseCommand values(String code, String name, boolean active, boolean isDefault) {
        return new SaveWarehouseCommand(10, code, name, null, active, isDefault);
    }

    private StockSettings settings(String min, String max, String location) {
        return new StockSettings(10, laptop, dec(min), dec(max), location);
    }

    private void count(UUID warehouse, String expected, String counted) {
        adjustments.adjust(new AdjustStockCommand(10, warehouse, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(laptop, dec(expected), dec(counted)))), ACTOR);
    }

    private Map<UUID, BigDecimal> reserve(UUID id, UUID warehouse, String quantity) {
        return StockChecks.byProduct(reservations.reserve(new StockReservation(10, warehouse, id, Map.of(laptop, dec(quantity))), false));
    }

    private StockMovementEvent move(SourceType type, Direction direction, String quantity, UUID warehouse) {
        return StockMovementEvent.of(Instant.now(), 10, new Source(type, UUID.randomUUID(), "DOC-1"), direction,
            List.of(new Line(laptop, dec(quantity), warehouse)));
    }

    private static StockLevelQuery query(UUID warehouse, String text, StockStatus status) {
        return new StockLevelQuery(10, warehouse, null, text, status, false, 0, 20);
    }

    private List<String> show(UUID warehouse, String text, StockStatus status) {
        return levels.listStockLevels(query(warehouse, text, status)).items().stream()
            .map(stockLevel -> stockLevel.sku() + " "
            + stockLevel.onHand().stripTrailingZeros().toPlainString() + " " + stockLevel.available()
            .stripTrailingZeros().toPlainString() + " "
            + stockLevel.status()).toList();
    }

    private StockLevel level(UUID warehouse) {
        return levels.listStockLevels(query(warehouse, "", null)).items().getFirst();
    }

    private void assertStock(String inMainWarehouse, Warehouse branchWarehouse, String inBranchWarehouse,
        String total) {
        assertEquals(0, StockChecks.onHand(jdbc, laptop, mainWarehouse.id()).compareTo(dec(inMainWarehouse)));
        assertEquals(0, StockChecks.onHand(jdbc, laptop, branchWarehouse.id()).compareTo(dec(inBranchWarehouse)));
        assertEquals(0, products.get(10, laptop).getCurrentStock().compareTo(dec(total)));
    }

    private static void assertRejected(String message, Executable action) {
        assertEquals(message, assertThrows(ServiceException.class, action).getMessage());
    }
}
