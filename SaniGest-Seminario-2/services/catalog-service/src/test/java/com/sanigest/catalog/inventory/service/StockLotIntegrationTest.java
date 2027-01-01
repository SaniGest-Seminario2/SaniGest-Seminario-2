package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLotQuery;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.StockShortage;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Lots and expiry dates, on PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockLotIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = BusinessDay.of(Instant.now());
    private static final LocalDate MARCH = TODAY.plusDays(60);
    private static final LocalDate MAY = TODAY.plusDays(120);

    @Autowired private ProductService products;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private StockTransferService transfers;
    @Autowired private StockLevelService levels;
    @Autowired private JdbcTemplate jdbc;

    private UUID milk;
    private UUID mainWarehouse;
    private UUID branchWarehouse;

    /** 5 units of the lot that expires in March and 10 of the one that expires in May. */
    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, products, product_sku_counters, processed_stock_movements, stock_adjustments,"
            + " stock_adjustment_sequences, stock_transfers, stock_transfer_sequences, outbox_events CASCADE");
        jdbc.update("TRUNCATE stock_movements, stock_reservations CASCADE");
        milk = products.create(byLot(10, "Leche", "LEC-1"), ACTOR).getId();
        mainWarehouse = jdbc.queryForObject("SELECT id FROM warehouses WHERE company_id = 10", UUID.class);
        branchWarehouse = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        count(line("MAY", MAY, "0", "10"), line("MAR", MARCH, "0", "5"));
    }

    @AfterEach
    void everythingAddsUp() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
        StockChecks.assertLotsAddUp(jdbc);
    }

    @Test
    void aSaleTakesFirstWhatExpiresFirstAndAReturnGoesBackToItsLots() {
        assertEquals("MAR 5, MAY 10", stock(mainWarehouse));
        UUID invoice = sell("7");
        assertEquals("MAY 8", stock(mainWarehouse));
        assertEquals("SALE MAR -5 MAY -2", history().getFirst());

        movements.apply(movement(SourceType.SALES_INVOICE, Direction.IN, invoice, UUID.randomUUID(), "6",
            mainWarehouse));
        assertEquals("MAR 5, MAY 9", stock(mainWarehouse));
        assertEquals("CUSTOMER_RETURN MAR 5 MAY 1", history().getFirst());
        // What is left of the invoice, and then what it never took.
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.IN, invoice, UUID.randomUUID(), "3",
            mainWarehouse));
        assertEquals("MAR 5, MAY 10,  2", stock(mainWarehouse));
    }

    /** The invoice takes the lots that were set aside for it, not those that other invoices left free in the meantime. */
    @Test
    void whatIsSetAsideIsWhatLeaves() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertEquals(Map.of(), reserve(first, mainWarehouse, "5", false));
        assertEquals(Map.of(), reserve(second, mainWarehouse, "4", false));
        assertEquals("MAR 5/5, MAY 10/4", reserved(mainWarehouse));
        reservations.release(10, first);
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.OUT, UUID.randomUUID(), second, "4",
            mainWarehouse));
        assertEquals("MAR 5/0, MAY 6/0", reserved(mainWarehouse));
    }

    @Test
    void anExpiredLotCanBeNeitherSoldNorSetAsideNorSent() {
        expire("MAR");
        assertEquals("10", plain(reserve(UUID.randomUUID(), mainWarehouse, "11", false).get(milk)));
        assertEquals("10", plain(reserve(UUID.randomUUID(), mainWarehouse, "11", true).get(milk)),
            "not even if the company sells what it does not have");
        var draft = transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null,
            List.of(new SaveStockTransferCommand.Line(milk, dec("11")))),
            UUID.randomUUID(), ACTOR);
        rejected("lines[0].quantity: transferNotAvailable(available=10)", () -> transfers.send(action(draft), ACTOR));

        var level = levels.listStockLevels(new StockLevelQuery(10, mainWarehouse, milk, "", null, false, 0, 20)).items()
            .getFirst();
        assertEquals("15 5 10", plain(level.onHand()) + " " + plain(level.expired()) + " " + plain(level.available()));
        assertEquals(ProductTracking.LOT, level.tracking());
        // On the day it expires it can still be sold.
        jdbc.update("UPDATE product_lots SET expires_on = ? WHERE lot = 'MAR'", TODAY);
        assertEquals(Map.of(), reserve(UUID.randomUUID(), mainWarehouse, "11", false));
    }

    /** An invoice from before the units ran out: what is missing is recorded, and no lot owes units. */
    @Test
    void aProductByLotNeverGoesBelowZero() {
        movements.apply(new StockMovementEvent(UUID.randomUUID(), StockMovementEvent.EVENT_TYPE, 1, Instant.now(), 10,
            new Source(SourceType.SALES_INVOICE, UUID.randomUUID(), "FAC-1"), Direction.OUT,
            List.of(new StockMovementEvent.Line(milk, dec("20"), mainWarehouse)),
            true, null, null, null, null));
        assertEquals("", stock(mainWarehouse));
        assertEquals("5", jdbc.queryForObject("SELECT trim_scale(missing)::text FROM stock_movements WHERE kind = 'SALE'", String.class));
    }

    @Test
    void aTransferCarriesItsLotsAndLosesFromThem() {
        var sent = transfers.send(action(draft("7")), ACTOR);
        assertEquals("MAY 8", stock(mainWarehouse));
        var partly = transfers.receive(action(sent), List.of(new SaveStockTransferCommand.Line(milk, dec("4"))), ACTOR);
        assertEquals("MAR 4", stock(branchWarehouse));
        transfers.close(action(partly), "Se rompieron", ACTOR);
        assertEquals("MAY 8", stock(mainWarehouse));
        assertEquals(List.of("ADJUSTMENT MAY -2", "ADJUSTMENT MAR -1", "TRANSFER_IN MAR 1 MAY 2", "TRANSFER_IN MAR 4", "TRANSFER_OUT MAR -5 MAY -2"),
            history().subList(0, 5));
    }

    @Test
    void whatIsReturnedToASupplierIsWhatItBrought() {
        UUID purchase = UUID.randomUUID();
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, purchase, UUID.randomUUID(), "3", mainWarehouse));
        assertEquals("MAR 5, MAY 10,  3", stock(mainWarehouse));
        movements.apply(movement(SourceType.PURCHASE, Direction.OUT, purchase, UUID.randomUUID(), "2", mainWarehouse));
        assertEquals("MAR 5, MAY 10,  1", stock(mainWarehouse));
    }

    /** Several receptions of a purchase, each one with its lots; what is returned leaves from them. */
    @Test
    void whatIsReceivedEntersItsLotsWithTheirDate() {
        UUID purchase = UUID.randomUUID();
        var juneAndMarch = List.of(new Lot("JUN", MAY.plusDays(30), dec("4")), new Lot("MAR", MARCH.plusDays(1), dec("1")));
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, purchase, UUID.randomUUID(),
            new StockMovementEvent.Line(milk, dec("6"), mainWarehouse, null, juneAndMarch)));
        assertEquals("MAR 6, MAY 10, JUN 4,  1", stock(mainWarehouse));
        assertEquals(List.of("MAR 6 " + (MARCH.plusDays(1))),
            page(new StockLotQuery(10, mainWarehouse, milk, "mar", null, 0, 20)));

        movements.apply(movement(SourceType.PURCHASE, Direction.OUT, purchase, UUID.randomUUID(), "5", mainWarehouse));
        assertEquals("MAR 5, MAY 10,  1", stock(mainWarehouse));
    }

    @Test
    void anInvoiceTakesTheLotsItChose() {
        UUID invoice = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        assertEquals(List.of(), reserve(event, "4", new LotQuantity("MAY", dec("3"))));
        assertEquals("MAR 5/1, MAY 10/3", reserved(mainWarehouse));
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.OUT, invoice, event,
            new StockMovementEvent.Line(milk, dec("4"), mainWarehouse, null, List.of(new Lot("MAY", null, dec("3"))))));
        assertEquals("MAR 4, MAY 7", stock(mainWarehouse));

        // The credit note of the line that did not choose, together with a part of the one that did.
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.IN, invoice, UUID.randomUUID(),
            new StockMovementEvent.Line(milk, dec("3"), mainWarehouse, null, List.of(new Lot("MAY", null, dec("2"))))));
        assertEquals("MAR 5, MAY 9", stock(mainWarehouse));
    }

    @Test
    void aChosenLotMustHaveItAndNotBeExpired() {
        expire("MAR");
        assertEquals("[MAR 0 true, MAY 10 false, NEW 0 false]", reserve(UUID.randomUUID(), "14", new LotQuantity("MAR", dec("1")),
            new LotQuantity("MAY", dec("11")), new LotQuantity("NEW", dec("1"))).stream()
            .map(stockShortage -> stockShortage.lot() + " " + plain(stockShortage.available()) + " "
                + stockShortage.expired()).sorted().toList().toString());
        // The lot has it, but not the rest of the product.
        var shortage = reserve(UUID.randomUUID(), "11", new LotQuantity("MAY", dec("2"))).getFirst();
        assertEquals("null 10", shortage.lot() + " " + plain(shortage.available()));
        assertEquals("MAR 5/0, MAY 10/0", reserved(mainWarehouse));
    }

    @Test
    void aTransferTakesTheLotItChose() {
        var draft = draft(new SaveStockTransferCommand.Line(milk, dec("6"), "MAY"));
        assertEquals("MAY", draft.lines().getFirst().lot());
        var sent = transfers.send(action(draft), ACTOR);
        assertEquals("MAR 5, MAY 4", stock(mainWarehouse));
        transfers.receive(action(sent), List.of(new SaveStockTransferCommand.Line(milk, dec("6"))), ACTOR);
        assertEquals("MAY 6", stock(branchWarehouse));

        var tooMany = draft(new SaveStockTransferCommand.Line(milk, dec("5"), "MAY"));
        rejected("lines[0].quantity: transferNotAvailable(available=4)", () -> transfers.send(action(tooMany), ACTOR));
        expire("MAR");
        var expired = draft(new SaveStockTransferCommand.Line(milk, dec("1"), "MAR"));
        rejected("lines[0].lot: lotExpired", () -> transfers.send(action(expired), ACTOR));
        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "3", "1"), ACTOR).getId();
        rejected("lines[0].lot: lotNotTracked", () -> draft(new SaveStockTransferCommand.Line(paper, dec("1"), "MAR")));
    }

    @Test
    void eachLotIsCountedOnItsOwn() {
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, UUID.randomUUID(), UUID.randomUUID(), "3",
            mainWarehouse));
        // What entered without a lot goes to one.
        var result = count(line("", null, "3", "0"), line("JUN", null, "0", "3"), line("MAR", null, "5", "5"));
        assertEquals("1 1", result.counted() + " " + result.changed());
        assertEquals("MAR 5, MAY 10, JUN 3", stock(mainWarehouse));

        rejected("lines[0].lot: lotRequired", () -> count(line("", null, "0", "1")));
        rejected("lines[0].countedStock: stockChanged(stock=5)", () -> count(line("MAR", null, "15", "4")));
        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "3", "1"), ACTOR).getId();
        rejected("lines[0].lot: lotNotTracked",
            () -> count(new AdjustStockCommand.Line(paper, "MAR", null, dec("3"), dec("2"))));
    }

    /** The date belongs to the lot: correcting it in a warehouse corrects it in all of them. */
    @Test
    void theDateOfALotIsTheSameEverywhere() {
        var sent = transfers.send(action(draft("2")), ACTOR);
        transfers.receive(action(sent), List.of(new SaveStockTransferCommand.Line(milk, dec("2"))), ACTOR);
        count(line("MAR", MAY.plusDays(1), "3", "3"));
        assertEquals(List.of("MAY 10 " + MAY, "MAR 3 " + MAY.plusDays(1), "MAR 2 " + MAY.plusDays(1)).stream().sorted().toList(),
            page(new StockLotQuery(10, null, null, "", null, 0, 20)).stream().sorted().toList());
    }

    @Test
    void onlyWhatExpiredIsTakenOutAsExpired() {
        rejected("lines[0].lot: lotNotExpired", () -> adjust(StockAdjustmentReason.EXPIRED, "Vencida", line("MAR", null, "5", "0")));
        rejected("lines[0].lot: lotNotExpired", () -> adjust(StockAdjustmentReason.EXPIRED, "Vencida", line("NEW", null, "0", "0")));
        expire("MAR");
        adjust(StockAdjustmentReason.EXPIRED, "Vencida", line("MAR", null, "5", "0"));
        assertEquals("MAY 10", stock(mainWarehouse));
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT reason FROM stock_adjustments ORDER BY created_at DESC LIMIT 1", String.class));
    }

    @Test
    void lotsAreListedByExpiryAndOnlyThoseOfTheCompany() {
        UUID other = products.create(byLot(20, "Leche", "LEC-1"), ACTOR).getId();
        adjustments.adjust(new AdjustStockCommand(20, null, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(other, "MAR", MAY, dec("0"), dec("9")))), ACTOR);

        assertEquals(List.of("MAR 5 " + MARCH, "MAY 10 " + MAY), page(new StockLotQuery(10, null, null, "", null, 0, 20)));
        assertEquals(List.of("MAR 5 " + MARCH), page(new StockLotQuery(10, mainWarehouse, milk, "", MARCH, 0, 20)));
        assertEquals(List.of(), page(new StockLotQuery(10, mainWarehouse, milk, "", MARCH.minusDays(1), 0, 20)));
        assertEquals(List.of("MAY 10 " + MAY), page(new StockLotQuery(10, null, null, "may", null, 0, 20)));
        assertEquals(List.of(), page(new StockLotQuery(10, branchWarehouse, null, "", null, 0, 20)));
        assertEquals(List.of(), page(new StockLotQuery(10, null, other, "", null, 0, 20)));
        // The date of a lot of another company did not change this one's.
        assertEquals(List.of("MAR 9 " + MAY), page(new StockLotQuery(20, null, null, "", null, 0, 20)));
        rejected("warehouseId: warehouseNotFound",
            () -> page(new StockLotQuery(20, mainWarehouse, null, "", null, 0, 20)));
    }

    @Test
    void trackingOnlyChangesWithoutStock() {
        rejected("tracking: trackingHasStock", () -> edit(ProductTracking.NONE));
        assertEquals(ProductTracking.LOT, edit(null), "whoever does not send it does not change it");
        rejected("initialStock: lotInitialStock", () -> com.sanigest.catalog.policy.ProductPolicy.check(
            withTracking(tracked(10, "Yogur", "YOG-1", "3", "1"), ProductTracking.LOT)));

        count(line("MAR", null, "5", "0"), line("MAY", null, "10", "0"));
        assertEquals(ProductTracking.NONE, edit(ProductTracking.NONE));
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, UUID.randomUUID(), UUID.randomUUID(), "3",
            mainWarehouse));
        rejected("tracking: trackingHasStock", () -> edit(ProductTracking.LOT));
    }

    @Test
    void simultaneousInvoicesDoNotSetAsideTheSameLot() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var attempts = java.util.stream.IntStream.range(0, 8)
                .mapToObj(index -> (Callable<Boolean>) () -> reserve(UUID.randomUUID(), mainWarehouse, "3", true)
                    .isEmpty()).toList();
            int done = 0;
            for (var result : pool.invokeAll(attempts)) if (result.get()) done++;
            assertEquals(5, done);
        }
        assertEquals("MAR 5/5, MAY 10/10", reserved(mainWarehouse));
        jdbc.update("DELETE FROM stock_reservations");
    }

    private ProductTracking edit(ProductTracking tracking) {
        var current = products.get(10, milk);
        return products.update(new UpdateProductCommand(milk, current.getVersion(),
            withTracking(tracked(10, "Leche", "LEC-1", null, "1"), tracking)), ACTOR).getTracking();
    }

    /** Sells as Billing does: it sets the units aside and then takes them out. */
    private UUID sell(String quantity) {
        UUID invoice = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        assertEquals(Map.of(), reserve(event, mainWarehouse, quantity, false));
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.OUT, invoice, event, quantity, mainWarehouse));
        return invoice;
    }

    private Map<UUID, BigDecimal> reserve(UUID id, UUID warehouseId, String quantity, boolean allowNegative) {
        return StockChecks.byProduct(reservations.reserve(new StockReservation(10, warehouseId, id, Map.of(milk, dec(quantity))), allowNegative));
    }

    private StockMovementEvent movement(SourceType type, Direction direction, UUID document, UUID eventId, String quantity, UUID warehouseId) {
        return movement(type, direction, document, eventId, new StockMovementEvent.Line(milk, dec(quantity), warehouseId));
    }

    private StockMovementEvent movement(SourceType type, Direction direction, UUID document, UUID eventId, StockMovementEvent.Line line) {
        return new StockMovementEvent(eventId, StockMovementEvent.EVENT_TYPE, StockMovementEvent.EVENT_VERSION, Instant.now(), 10,
            new Source(type, document, "DOC-1"), direction, List.of(line), false, null, null, null, null);
    }

    private List<StockShortage> reserve(UUID id, String quantity, LotQuantity... chosen) {
        return reservations.reserve(new StockReservation(10, mainWarehouse, id, Map.of(milk, dec(quantity)),
            Map.of(milk, List.of(chosen))), true);
    }

    private StockTransfer draft(String quantity) {
        return draft(new SaveStockTransferCommand.Line(milk, dec(quantity)));
    }

    private StockTransfer draft(SaveStockTransferCommand.Line line) {
        return transfers.create(new SaveStockTransferCommand(10, mainWarehouse, branchWarehouse, null, List.of(line)),
            UUID.randomUUID(), ACTOR);
    }

    private static StockTransferAction action(StockTransfer transfer) {
        return new StockTransferAction(10, transfer.id(), UUID.randomUUID(), transfer.version());
    }

    private AdjustStockCommand.Line line(String lot, LocalDate expiresOn, String expected, String counted) {
        return new AdjustStockCommand.Line(milk, lot, expiresOn, dec(expected), dec(counted));
    }

    private StockAdjustment count(AdjustStockCommand.Line... lines) {
        return adjust(StockAdjustmentReason.COUNT, null, lines);
    }

    private StockAdjustment adjust(StockAdjustmentReason reason, String notes, AdjustStockCommand.Line... lines) {
        return adjustments.adjust(new AdjustStockCommand(10, mainWarehouse, UUID.randomUUID(), reason, notes,
            List.of(lines)), ACTOR);
    }

    private void expire(String lot) {
        jdbc.update("UPDATE product_lots SET expires_on = ? WHERE product_id = ? AND lot = ?", TODAY.minusDays(1), milk, lot);
    }

    private String stock(UUID warehouseId) {
        return lots("s.lot || ' ' || trim_scale(s.on_hand)", warehouseId);
    }

    private String reserved(UUID warehouseId) {
        return lots("""
            s.lot || ' ' || trim_scale(s.on_hand) || '/' || (SELECT trim_scale(coalesce(sum(quantity), 0)) FROM stock_reservation_lots
                WHERE product_id = s.product_id AND lot = s.lot)""", warehouseId);
    }

    private String lots(String expression, UUID warehouseId) {
        return String.join(", ", jdbc.queryForList("SELECT " + expression + """
             FROM stock_lots s JOIN product_lots d USING (product_id, lot)
            WHERE s.product_id = ? AND s.warehouse_id = ? AND s.on_hand > 0 ORDER BY d.expires_on NULLS LAST, s.lot DESC""", String.class, milk, warehouseId));
    }

    /** From most recent to oldest. */
    private List<String> history() {
        return movements.listHistory(new StockMovementQuery(10, milk, 0, 20)).items().stream()
            .map(stockMovement -> stockMovement.kind() + stockMovement.lots().stream()
            .map(lot -> " " + lot.lot() + " " + plain(lot.quantity())).collect(Collectors.joining())).toList();
    }

    private List<String> page(StockLotQuery query) {
        return levels.listLots(query).items().stream()
            .map(stockLot -> stockLot.stock().lot() + " " + plain(stockLot.stock().onHand()) + " " + stockLot.stock()
                .expiresOn()).toList();
    }

    private static CreateProductCommand byLot(long companyId, String name, String sku) {
        return withTracking(tracked(companyId, name, sku, null, "1"), ProductTracking.LOT);
    }

    private static void rejected(String message, Executable attempt) {
        var error = assertThrows(ServiceException.class, attempt);
        assertEquals(message, error.getMessage());
        assertEquals(ErrorCode.INVALID_ARGUMENT, error.getCode());
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
