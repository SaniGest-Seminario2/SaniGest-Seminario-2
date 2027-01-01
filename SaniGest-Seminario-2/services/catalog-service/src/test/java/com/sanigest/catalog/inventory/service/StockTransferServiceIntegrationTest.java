package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand.Line;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.query.StockTransferQuery;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.contract.inventory.event.StockValuedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Transfers between warehouses, on PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockTransferServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private ProductService products;
    @Autowired private Inventory inventory;
    @Autowired private StockTransferService transfers;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private StockRevaluationService revaluations;
    @Autowired private WarehouseService warehouses;
    @Autowired private KardexService kardex;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;

    private UUID laptop;
    private UUID mainWarehouse;
    private UUID branchWarehouse;

    /** Golden case: 30 in A and 15 in B, at 35,400.00. */
    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, products, product_sku_counters, processed_stock_movements, stock_movements,"
            + " stock_reservations, stock_adjustments, stock_adjustment_lines, stock_adjustment_sequences, stock_revaluations,"
            + " stock_revaluation_sequences, stock_transfers, stock_transfer_lines, stock_transfer_actions, stock_transfer_sequences,"
            + " outbox_events CASCADE");
        laptop = products.create(withCost(tracked(10, "Laptop", "LAP-1", "30", "1"), "35400.00"), ACTOR).getId();
        mainWarehouse = jdbc.queryForObject("SELECT id FROM warehouses WHERE company_id = 10", UUID.class);
        branchWarehouse = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        movements.apply(movement(SourceType.PURCHASE, Direction.IN,
            new StockMovementEvent.Line(laptop, dec("15"), branchWarehouse, dec("531000.00"))));
        jdbc.update("DELETE FROM outbox_events");
    }

    @AfterEach
    void everythingAddsUp() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
        assertEquals(List.of(), jdbc.queryForList("""
            SELECT p.sku FROM products p WHERE p.in_transit <> (
                SELECT coalesce(sum(l.quantity - l.received), 0) FROM stock_transfer_lines l JOIN stock_transfers t ON t.id = l.transfer_id
                WHERE t.status = 'IN_TRANSIT' AND l.product_id = p.id)""", String.class));
    }

    /** Sending 10 and receiving 8 leaves 20, 23 and 2 on the way; closing loses those 2 at the average cost. */
    @Test
    void whatIsMissingIsLostAtTheAverageCost() {
        var draft = draft("10");
        assertEquals("TRA-000001 DRAFT 0", describe(draft));
        assertStock("30 15 0 45 1593000.00");

        var sent = transfers.send(action(draft), ACTOR);
        assertEquals("TRA-000001 IN_TRANSIT 1", describe(sent));
        assertStock("20 15 10 45 1593000.00");

        var partly = transfers.receive(action(sent), lines("8"), ACTOR);
        assertEquals("TRA-000001 IN_TRANSIT 2", describe(partly));
        assertEquals(0, partly.lines().getFirst().pending().compareTo(dec("2")));
        assertStock("20 23 2 45 1593000.00");
        assertEquals(List.of(), events(), "moving goods inside the company is not published for the accounting");

        var closed = transfers.close(action(partly), "Se perdió una caja", ACTOR);
        assertEquals("TRA-000001 RECEIVED 3", describe(closed));
        assertEquals("Se perdió una caja AJU-000001", closed.closeReason() + " " + closed.adjustmentNumber());
        assertNotNull(closed.receivedAt());
        assertStock("20 23 0 43 1522200.00");
        assertEquals("LOSS Se perdió una caja", jdbc.queryForObject("SELECT reason || ' ' || notes FROM stock_adjustments", String.class));
        var event = events().getFirst();
        assertEquals(1, events().size());
        assertEquals(StockValuedEvent.Kind.ADJUSTMENT, event.data().kind());
        assertEquals("-2 -70800.00", plain(event.data().lines().getFirst().quantity()) + " " + event.data().lines().getFirst().value());

        // The company's balance only changes with the loss; each warehouse's, with every movement.
        assertEquals(List.of("INITIAL 30 30", "PURCHASE 15 45", "TRANSFER_OUT -10 45", "TRANSFER_IN 8 45", "TRANSFER_IN 2 45",
            "ADJUSTMENT -2 43"), rows(null));
        assertEquals(List.of("INITIAL 30 30", "TRANSFER_OUT -10 20", "TRANSFER_IN 2 22", "ADJUSTMENT -2 20"),
            rows(mainWarehouse));
        assertEquals(List.of("PURCHASE 15 15", "TRANSFER_IN 8 23"), rows(branchWarehouse));
    }

    @Test
    void itIsFinishedWhenEverythingHasArrived() {
        var sent = transfers.send(action(draft("10")), ACTOR);
        var partly = transfers.receive(action(sent), lines("4"), ACTOR);
        var done = transfers.receive(action(partly), lines("6"), ACTOR);
        assertEquals(StockTransferStatus.RECEIVED, done.status());
        assertNull(done.adjustmentNumber());
        assertStock("20 25 0 45 1593000.00");
        rejected("status: transferNotInTransit", () -> transfers.receive(action(done), lines("1"), ACTOR));
        rejected("status: transferNotInTransit", () -> transfers.close(action(done), "x", ACTOR));
    }

    @Test
    void repeatingAnActionChangesNothing() {
        var values = values(mainWarehouse, branchWarehouse, "10");
        UUID key = UUID.randomUUID();
        var draft = transfers.create(values, key, ACTOR);
        assertEquals(draft.id(), transfers.create(values, key, ACTOR).id());

        var send = action(draft);
        var sent = transfers.send(send, ACTOR);
        assertEquals(sent, transfers.send(send, ACTOR));
        var receive = action(sent);
        transfers.receive(receive, lines("4"), ACTOR);
        transfers.receive(receive, lines("4"), ACTOR);
        assertStock("20 19 6 45 1593000.00");
        assertEquals(List.of("CREATE", "SEND", "RECEIVE"), jdbc.queryForList(
            "SELECT action FROM stock_transfer_actions WHERE actor = ? ORDER BY created_at", String.class, ACTOR));
    }

    /** Neither in the source, where they no longer are, nor in the destination, where they have not arrived. */
    @Test
    void whatIsInTransitCannotBeSold() {
        transfers.send(action(draft("30")), ACTOR);
        assertEquals(0, reserve(mainWarehouse, "1").get(laptop).signum());
        assertEquals(0, reserve(branchWarehouse, "16").get(laptop).compareTo(dec("15")));
        rejected("lines[0].quantity: transferNotAvailable(available=0)", () -> transfers.send(action(draft("1")), ACTOR));
    }

    @Test
    void whatAnInvoiceSetAsideCannotBeSent() {
        assertTrue(reserve(mainWarehouse, "25").isEmpty());
        var draft = draft("6");
        rejected("lines[0].quantity: transferNotAvailable(available=5)", () -> transfers.send(action(draft), ACTOR));
        assertStock("30 15 0 45 1593000.00");
        jdbc.update("UPDATE stock_reservations SET expires_at = now() - interval '1 minute'");
        assertEquals(StockTransferStatus.IN_TRANSIT, transfers.send(action(draft), ACTOR).status());
    }

    @Test
    void onlyADraftCanBeChangedOrCancelled() {
        var draft = draft("10");
        var changed = transfers.update(draft.id(), values(branchWarehouse, mainWarehouse, "3"), draft.version(), ACTOR);
        assertEquals(branchWarehouse, changed.fromWarehouseId());
        assertEquals(0, changed.lines().getFirst().quantity().compareTo(dec("3")));
        assertEquals(ErrorCode.ALREADY_EXISTS, assertThrows(ServiceException.class,
            () -> transfers.update(draft.id(), values(mainWarehouse, branchWarehouse, "4"), draft.version(), ACTOR))
            .getCode());

        var other = draft("1");
        var cancelled = transfers.cancel(action(other), ACTOR);
        assertEquals(StockTransferStatus.CANCELLED, cancelled.status());
        rejected("status: transferNotDraft", () -> transfers.send(action(cancelled), ACTOR));

        var sent = transfers.send(action(changed), ACTOR);
        rejected("status: transferNotDraft", () -> transfers.cancel(action(sent), ACTOR));
        rejected("status: transferNotDraft",
            () -> transfers.update(sent.id(), values(mainWarehouse, branchWarehouse, "4"), sent.version(), ACTOR));
        assertEquals(List.of("TRA-000002", "TRA-000001"), page(10, null));
        assertEquals(List.of("TRA-000001"), page(10, StockTransferStatus.IN_TRANSIT));
    }

    @Test
    void aDraftSaysTwoActiveWarehousesOfTheCompanyAndProductsWithStock() {
        rejected("toWarehouseId: transferSameWarehouse", () -> create(values(mainWarehouse, mainWarehouse, "1")));
        UUID foreign = StockChecks.addWarehouse(jdbc, 20, "ALM-09", "Ajeno");
        rejected("toWarehouseId: warehouseNotFound", () -> create(values(mainWarehouse, foreign, "1")));
        jdbc.update("UPDATE warehouses SET active = FALSE WHERE id = ?", branchWarehouse);
        rejected("toWarehouseId: warehouseInactive", () -> create(values(mainWarehouse, branchWarehouse, "1")));
        jdbc.update("UPDATE warehouses SET active = TRUE WHERE id = ?", branchWarehouse);
        UUID service = products.create(service(10, "Instalación", "SRV-1"), ACTOR).getId();
        rejected("lines[1].productId: stockNotTracked",
            () -> create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
            List.of(new Line(laptop, dec("1")), new Line(service, dec("1"))))));
    }

    @Test
    void moreThanWhatIsMissingCannotArrive() {
        var sent = transfers.send(action(draft("10")), ACTOR);
        rejected("lines[0].quantity: transferNotPending(pending=10)", () -> transfers.receive(action(sent), lines("11"), ACTOR));
        rejected("lines[0].productId: transferWithoutProduct",
            () -> transfers.receive(action(sent), List.of(new Line(UUID.randomUUID(), dec("1"))), ACTOR));
        assertStock("20 15 10 45 1593000.00");
    }

    @Test
    void anotherCompanyNeitherSeesNorTouchesIt() {
        var draft = draft("10");
        for (Executable attempt : List.<Executable>of(() -> transfers.get(20, draft.id()),
                () -> transfers.update(draft.id(),
                    new SaveStockTransferCommand(20, mainWarehouse, branchWarehouse, null, lines("1")), 0, ACTOR),
                () -> transfers.send(new StockTransferAction(20, draft.id(), UUID.randomUUID(), 0), ACTOR),
                () -> transfers.cancel(new StockTransferAction(20, draft.id(), UUID.randomUUID(), 0), ACTOR))) {
            assertEquals(ErrorCode.NOT_FOUND, assertThrows(ServiceException.class, attempt).getCode());
        }
        assertEquals(List.of(), page(20, null));
        assertEquals("TRA-000001 DRAFT 0", describe(transfers.get(10, draft.id())));
    }

    /** With everything on the way there is no warehouse with units, but there is a value to correct and tracking to keep. */
    @Test
    void whatIsInTransitStillCountsInTheCompany() {
        transfers.send(action(draft("30")), ACTOR);
        transfers.send(action(create(values(branchWarehouse, mainWarehouse, "15"))), ACTOR);
        assertStock("0 0 45 45 1593000.00");

        revaluations.revalue(new RevalueStockCommand(10, UUID.randomUUID(), laptop, dec("100.00"), "Error"), ACTOR);
        assertStock("0 0 45 45 4500.00");
        rejected("trackInventory: itemHasStock",
            () -> transaction.executeWithoutResult(transaction -> inventory.trackingStopped(10, laptop)));
        rejected("active: warehouseInUse",
            () -> warehouses.update(branchWarehouse,
                new SaveWarehouseCommand(10, "ALM-02", "Sucursal", null, false, false), 0, ACTOR));
        assertEquals(0, products.get(10, laptop).getInTransit().compareTo(dec("45")));
    }

    /** What was sold in the meantime leaves the source owing units: the loss is still taken out of it. */
    @Test
    void itCanBeClosedIfTheSourceOwesUnits() {
        var sent = transfers.send(action(draft("10")), ACTOR);
        jdbc.update("UPDATE stock_levels SET on_hand = -5 WHERE warehouse_id = ?", mainWarehouse);
        jdbc.update("UPDATE products SET current_stock = 20 WHERE id = ?", laptop);
        jdbc.update("UPDATE stock_movements SET quantity = quantity - 25 WHERE kind = 'INITIAL'");
        assertEquals(StockTransferStatus.RECEIVED, transfers.close(action(sent), "Robo", ACTOR).status());
        assertEquals(0, StockChecks.onHand(jdbc, laptop, mainWarehouse).compareTo(dec("-5")));
    }

    @Test
    void simultaneousSendsDoNotTakeMoreThanThereIs() throws Exception {
        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "30", "1"), ACTOR).getId();
        var drafts = new ArrayList<StockTransfer>();
        for (int i = 0; i < 8; i++) {
            var both = List.of(new Line(laptop, dec("10")), new Line(paper, dec("10")));
            drafts.add(create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
                i % 2 == 0 ? both : both.reversed())));
        }
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = pool.invokeAll(drafts.stream().map(draft -> (Callable<Boolean>) () -> {
                try {
                    transfers.send(action(draft), ACTOR);
                    return true;
                } catch (ServiceException entry) {
                    return false;
                }
            }).toList());
            int sent = 0;
            for (var result : results) if (result.get()) sent++;
            assertEquals(3, sent);
        }
        assertStock("0 15 30 45 1593000.00");
    }

    private StockTransfer draft(String quantity) {
        return create(values(mainWarehouse, branchWarehouse, quantity));
    }

    private StockTransfer create(SaveStockTransferCommand values) {
        return transfers.create(values, UUID.randomUUID(), ACTOR);
    }

    private SaveStockTransferCommand values(UUID from, UUID to, String quantity) {
        return new SaveStockTransferCommand(10, from, to, null, lines(quantity));
    }

    private List<Line> lines(String quantity) {
        return List.of(new Line(laptop, dec(quantity)));
    }

    private static StockTransferAction action(StockTransfer transfer) {
        return new StockTransferAction(10, transfer.id(), UUID.randomUUID(), transfer.version());
    }

    private Map<UUID, BigDecimal> reserve(UUID warehouseId, String quantity) {
        return StockChecks.byProduct(reservations.reserve(new StockReservation(10, warehouseId, UUID.randomUUID(), Map.of(laptop, dec(quantity))), false));
    }

    private static void rejected(String message, Executable attempt) {
        var error = assertThrows(ServiceException.class, attempt);
        assertEquals(message, error.getMessage());
        assertEquals(ErrorCode.INVALID_ARGUMENT, error.getCode());
    }

    private static String describe(StockTransfer transfer) {
        return transfer.number() + " " + transfer.status() + " " + transfer.version();
    }

    private List<String> page(long companyId, StockTransferStatus status) {
        return transfers.listTransfers(new StockTransferQuery(companyId, status, 0, 20)).items().stream()
            .map(StockTransfer::number).toList();
    }

    /** Units in A, in B, in transit and in all, and their value. */
    private void assertStock(String expected) {
        assertEquals(expected, jdbc.queryForObject("""
            SELECT concat_ws(' ', trim_scale((SELECT on_hand FROM stock_levels WHERE product_id = p.id AND warehouse_id = ?)),
                trim_scale((SELECT on_hand FROM stock_levels WHERE product_id = p.id AND warehouse_id = ?)),
                trim_scale(in_transit), trim_scale(current_stock), inventory_value)
            FROM products p WHERE id = ?""", String.class, mainWarehouse, branchWarehouse, laptop));
    }

    private List<String> rows(UUID warehouseId) {
        return kardex.getPage(new KardexQuery(10, laptop, warehouseId, null, null, null, 0, 20)).page().items().stream()
            .map(entry -> entry.kind() + " " + plain(entry.quantity()) + " " + plain(entry.balance().quantity()))
            .toList();
    }

    private static StockMovementEvent movement(SourceType type, Direction direction, StockMovementEvent.Line... lines) {
        return StockMovementEvent.of(Instant.now(), 10, new Source(type, UUID.randomUUID(), "DOC-1"), direction, List.of(lines));
    }

    private List<StockValuedEvent> events() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = 'inventory.valued-movements.v1'"
            + " ORDER BY created_at", String.class).stream().map(json -> JSON.readValue(json, StockValuedEvent.class)).toList();
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
