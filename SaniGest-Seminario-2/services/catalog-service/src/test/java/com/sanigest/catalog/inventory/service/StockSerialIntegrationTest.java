package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockSerialQuery;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.StockSerial;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.status.SerialStatus;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Lot;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Serial numbers, on PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockSerialIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final LocalDate SOLD_ON = LocalDate.of(2027, 1, 31);

    @Autowired private ProductService products;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private StockTransferService transfers;
    @Autowired private StockLevelService levels;
    @Autowired private JdbcTemplate jdbc;

    private UUID laptop;
    private UUID mainWarehouse;
    private UUID branchWarehouse;
    private UUID purchase;

    /** Three laptops arrive with a purchase. */
    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, products, product_sku_counters, processed_stock_movements, stock_adjustments,"
            + " stock_adjustment_sequences, stock_transfers, stock_transfer_sequences, outbox_events CASCADE");
        jdbc.update("TRUNCATE stock_movements, stock_reservations CASCADE");
        laptop = products.create(serialized(10, "Laptop", "LAP-1", 13), ACTOR).getId();
        mainWarehouse = jdbc.queryForObject("SELECT id FROM warehouses WHERE company_id = 10", UUID.class);
        branchWarehouse = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        purchase = UUID.randomUUID();
        move(SourceType.PURCHASE, Direction.IN, purchase, "CMP-1", "S1", "S2", "S3");
    }

    @AfterEach
    void everythingAddsUp() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
        StockChecks.assertLotsAddUp(jdbc);
        // Each serial in a warehouse is its unit there, and only there.
        assertEquals(List.of(), jdbc.queryForList("""
            SELECT serial FROM (SELECT product_id, serial, warehouse_id FROM stock_serials WHERE warehouse_id IS NOT NULL) s
                FULL JOIN (SELECT product_id, lot AS serial, warehouse_id, on_hand FROM stock_lots WHERE on_hand > 0 AND lot <> '') l
                USING (product_id, serial, warehouse_id)
            WHERE l.on_hand IS DISTINCT FROM 1""", String.class));
    }

    /** The laptop's serial leads to its purchase, its sale, its customer and its warranty. */
    @Test
    void aSerialTellsWhereItCameFromAndWhoHasIt() {
        var sale = sell("S2");
        var serial = find("s2").getFirst();
        assertEquals(new StockSerial(laptop, "Laptop", "LAP-1", "S2", SerialStatus.SOLD, null, new StockSerial.Reference(purchase, "CMP-1"),
            new StockSerial.Reference(sale, "FAC-1"), CUSTOMER, LocalDate.of(2028, 2, 29)), serial);
        assertEquals("S1 IN_STOCK, S2 SOLD, S3 IN_STOCK", state());
    }

    @Test
    void aSoldSerialCannotBeSoldAgainUntilACreditNoteBringsItBack() {
        var sale = sell("S2");
        assertEquals(List.of("S2 0"), shortages("S2"));
        move(SourceType.SALES_INVOICE, Direction.IN, sale, "FAC-1", "S2");
        var serial = find("s2").getFirst();
        assertEquals(SerialStatus.IN_STOCK, serial.status());
        assertEquals(mainWarehouse, serial.warehouseId());
        assertNull(serial.sale());
        assertNull(serial.customerId());
        assertNull(serial.warrantyUntil());
        assertEquals("CMP-1", serial.purchase().number());
        sell("S2");
        assertEquals("S1 IN_STOCK, S2 SOLD, S3 IN_STOCK", state());
    }

    @Test
    void simultaneousInvoicesDoNotSetAsideTheSameSerial() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var attempts = IntStream.range(0, 8).mapToObj(index -> (Callable<Boolean>) () -> shortages("S1").isEmpty())
                .toList();
            int done = 0;
            for (var result : pool.invokeAll(attempts)) if (result.get()) done++;
            assertEquals(1, done);
        }
        jdbc.update("DELETE FROM stock_reservations");
    }

    /** The purchase already exists: its repeated unit enters without a serial, and a count identifies it. */
    @Test
    void aSerialThatIsAlreadyInStockDoesNotEnterTwice() {
        move(SourceType.PURCHASE, Direction.IN, UUID.randomUUID(), "CMP-2", "S3", "S4");
        assertEquals("S1 IN_STOCK, S2 IN_STOCK, S3 IN_STOCK, S4 IN_STOCK", state());
        assertEquals("CMP-1", find("S3").getFirst().purchase().number());
        assertEquals("1", onHand(""));
        count(StockAdjustmentReason.COUNT, line("", "1", "0"), line("S5", "0", "1"));
        assertEquals("0 1", onHand("") + " " + onHand("S5"));
        assertNull(find("S5").getFirst().purchase());
    }

    @Test
    void whatIsReturnedToTheSupplierIsWhatItSays() {
        move(SourceType.PURCHASE, Direction.OUT, purchase, "CMP-1", "S3");
        assertEquals("S1 IN_STOCK, S2 IN_STOCK, S3 RETURNED_TO_SUPPLIER", state());
        // It sends it again, repaired.
        move(SourceType.PURCHASE, Direction.IN, UUID.randomUUID(), "CMP-2", "S3");
        assertEquals("IN_STOCK CMP-2", find("S3").getFirst().status() + " " + find("S3").getFirst().purchase().number());
    }

    @Test
    void aCountSaysWhichOnesAreThere() {
        count(StockAdjustmentReason.LOSS, line("S1", "1", "0"));
        assertEquals("S1 LOST, S2 IN_STOCK, S3 IN_STOCK", state());
        count(StockAdjustmentReason.COUNT, line("S1", "0", "1"), line("S2", "1", "1"));
        assertEquals("S1 IN_STOCK, S2 IN_STOCK, S3 IN_STOCK", state());

        rejected("lines[0].countedStock: serialOneUnit", () -> count(StockAdjustmentReason.COUNT, line("S9", "0", "2")));
        rejected("lines[0].countedStock: serialOneUnit", () -> count(StockAdjustmentReason.COUNT, line("S1", "1", "0.5")));
        rejected("lines[0].lot: serialRequired", () -> count(StockAdjustmentReason.COUNT, line("", "0", "1")));
        rejected("lines[0].expiresOn: fieldNotAllowed", () -> count(StockAdjustmentReason.COUNT,
            new AdjustStockCommand.Line(laptop, "S1", SOLD_ON, dec("1"), dec("1"))));
        rejected("lines[0].lot: serialInStock",
            () -> adjustments.adjust(new AdjustStockCommand(10, branchWarehouse, UUID.randomUUID(),
            StockAdjustmentReason.COUNT, null, List.of(line("S1", "0", "1"))), ACTOR));
    }

    @Test
    void aTransferCarriesTheSerialAndItCanBeLostOnTheWay() {
        var draft = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
            List.of(new SaveStockTransferCommand.Line(laptop, dec("1"), null, List.of("S1")))), UUID.randomUUID(), ACTOR);
        var sent = transfers.send(new StockTransferAction(10, draft.id(), UUID.randomUUID(), draft.version()), ACTOR);
        assertEquals("IN_STOCK null", find("S1").getFirst().status() + " " + find("S1").getFirst().warehouseId());
        rejected("lines[0].lot: serialInStock", () -> count(StockAdjustmentReason.COUNT, line("S1", "0", "1")));
        transfers.receive(new StockTransferAction(10, sent.id(), UUID.randomUUID(), sent.version()),
            List.of(new SaveStockTransferCommand.Line(laptop, dec("1"))), ACTOR);
        assertEquals(branchWarehouse, find("S1").getFirst().warehouseId());

        var second = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
            List.of(new SaveStockTransferCommand.Line(laptop, dec("1"), null, List.of("S2")))), UUID.randomUUID(), ACTOR);
        second = transfers.send(new StockTransferAction(10, second.id(), UUID.randomUUID(), second.version()), ACTOR);
        transfers.close(new StockTransferAction(10, second.id(), UUID.randomUUID(), second.version()), "Robo", ACTOR);
        assertEquals("S1 IN_STOCK, S2 LOST, S3 IN_STOCK", state());
    }

    /** Some arrive and the rest does not: each one is known. */
    @Test
    void aTransferSaysWhichOnesItTakesAndWhichOnesArrive() {
        rejected("lines[0].lot: lotNotTracked", () -> send(new SaveStockTransferCommand.Line(laptop, dec("1"), "S1")));
        rejected("lines[0].serials: serialsMustMatch(quantity=2)", () -> send(taking("2", "S1")));
        rejected("lines[0].quantity: mustBeInteger", () -> send(taking("1.5", "S1", "S2")));
        rejected("lines[0].serials: serialNotAvailable(serial=S9)", () -> send(taking("2", "S1", "S9")));
        assertEquals(List.of(), shortages("S3"));
        rejected("lines[0].serials: serialNotAvailable(serial=S3)", () -> send(taking("1", "S3")));
        jdbc.update("DELETE FROM stock_reservations");

        var sent = send(taking("3", "S1", "S2", "S3"));
        rejected("lines[0].serials: serialsMustMatch(quantity=2)", () -> receive(sent, taking("2")));
        rejected("lines[0].serials: serialNotInDocument(serial=S9)", () -> receive(sent, taking("1", "S9")));
        var partly = receive(sent, taking("1", "S2"));
        assertEquals("[S1, S2, S3] [S2]", partly.lines().getFirst().serials() + " " + partly.lines().getFirst().receivedSerials());
        assertEquals(branchWarehouse, find("S2").getFirst().warehouseId());
        rejected("lines[0].serials: serialNotInDocument(serial=S2)", () -> receive(partly, taking("1", "S2")));
        var last = receive(partly, taking("2"));
        assertEquals(List.of("S2", "S1", "S3"), last.lines().getFirst().receivedSerials());
        assertEquals(List.of("S1", "S2", "S3"), page(10, branchWarehouse, null, null, ""));

        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "3", "1"), ACTOR).getId();
        rejected("lines[0].serials: serialNotTracked", () -> send(line(paper, "1", "S1")));
    }

    @Test
    void theDocumentsKnowWhichOnesAreInStockAndWhereTheyCanLeaveFrom() {
        sell("S2");
        shortages("S3");
        assertEquals(Map.of("S1", Optional.of(mainWarehouse), "S3", Optional.empty()),
            levels.stockedSerials(10, laptop, List.of("S1", "S2", "S3", "S9")));
        assertEquals(Map.of(), levels.stockedSerials(20, laptop, List.of("S1")));
        jdbc.update("DELETE FROM stock_reservations");
    }

    @Test
    void serialsAreOnlyThoseOfTheCompanyAndCanBeFiltered() {
        UUID other = products.create(serialized(20, "Laptop", "LAP-1", null), ACTOR).getId();
        adjustments.adjust(new AdjustStockCommand(20, null, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(other, "S1", null, dec("0"), dec("1")))), ACTOR);
        sell("S2");

        assertEquals(List.of("S1", "S2", "S3"), page(10, null, null, null, "laptop"));
        assertEquals(List.of("S2"), page(10, null, laptop, SerialStatus.SOLD, ""));
        assertEquals(List.of("S1", "S3"), page(10, mainWarehouse, null, null, ""));
        assertEquals(List.of(), page(10, null, other, null, ""));
        assertEquals(List.of("S1"), page(20, null, null, null, ""));
        rejected("warehouseId: warehouseNotFound", () -> page(20, mainWarehouse, null, null, ""));
    }

    private static SaveStockTransferCommand.Line line(UUID product, String quantity, String... serials) {
        return new SaveStockTransferCommand.Line(product, dec(quantity), null, List.of(serials));
    }

    private SaveStockTransferCommand.Line taking(String quantity, String... serials) {
        return line(laptop, quantity, serials);
    }

    private StockTransfer send(SaveStockTransferCommand.Line line) {
        var draft = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
            List.of(line)), UUID.randomUUID(), ACTOR);
        return transfers.send(new StockTransferAction(10, draft.id(), UUID.randomUUID(), draft.version()), ACTOR);
    }

    private StockTransfer receive(StockTransfer sent, SaveStockTransferCommand.Line line) {
        return transfers.receive(new StockTransferAction(10, sent.id(), UUID.randomUUID(), sent.version()), List.of(line), ACTOR);
    }

    private UUID sell(String... serials) {
        UUID sale = UUID.randomUUID();
        move(SourceType.SALES_INVOICE, Direction.OUT, sale, "FAC-1", serials);
        return sale;
    }

    private void move(SourceType type, Direction direction, UUID document, String number, String... serials) {
        var line = new StockMovementEvent.Line(laptop, new BigDecimal(serials.length), mainWarehouse, null,
            Stream.of(serials).map(serial -> new Lot(serial, null, BigDecimal.ONE)).toList());
        movements.apply(new StockMovementEvent(UUID.randomUUID(), StockMovementEvent.EVENT_TYPE, StockMovementEvent.EVENT_VERSION,
            Instant.now(), 10, new Source(type, document, number), direction, List.of(line), false, SOLD_ON, null, null,
            type == SourceType.SALES_INVOICE ? CUSTOMER : null));
    }

    /** What falls short when it is set aside for an invoice. */
    private List<String> shortages(String serial) {
        return reservations.reserve(new StockReservation(10, mainWarehouse, UUID.randomUUID(),
            Map.of(laptop, BigDecimal.ONE),
                Map.of(laptop, List.of(new LotQuantity(serial, BigDecimal.ONE)))), true).stream()
            .map(stockShortage -> stockShortage.lot() + " " + stockShortage.available().stripTrailingZeros()
                .toPlainString()).toList();
    }

    private AdjustStockCommand.Line line(String serial, String expected, String counted) {
        return new AdjustStockCommand.Line(laptop, serial, null, dec(expected), dec(counted));
    }

    private void count(StockAdjustmentReason reason, AdjustStockCommand.Line... lines) {
        adjustments.adjust(new AdjustStockCommand(10, mainWarehouse, UUID.randomUUID(), reason, "Conteo",
            List.of(lines)), ACTOR);
    }

    private List<StockSerial> find(String text) {
        return levels.listSerials(new StockSerialQuery(10, null, laptop, null, text, 0, 20)).items();
    }

    private String state() {
        return String.join(", ", find("").stream().map(stockSerial -> stockSerial.serial() + " " + stockSerial.status())
            .toList());
    }

    private List<String> page(long companyId, UUID warehouseId, UUID productId, SerialStatus status, String text) {
        return levels.listSerials(new StockSerialQuery(companyId, warehouseId, productId, status, text, 0, 20)).items()
            .stream()
            .map(StockSerial::serial).toList();
    }

    private String onHand(String lot) {
        return jdbc.queryForObject("SELECT trim_scale(on_hand)::text FROM stock_lots WHERE product_id = ? AND warehouse_id = ? AND lot = ?",
            String.class, laptop, mainWarehouse, lot);
    }

    private static void rejected(String message, Executable attempt) {
        var error = assertThrows(ServiceException.class, attempt);
        assertEquals(message, error.getMessage());
        assertEquals(ErrorCode.INVALID_ARGUMENT, error.getCode());
    }
}
