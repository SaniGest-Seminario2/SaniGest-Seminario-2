package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.mappers.InventoryGrpcMapper;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.contract.inventory.event.StockValuedEvent;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Kardex, revaluations and the event for the accounting, on PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class KardexIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDate MARCH = LocalDate.of(2026, 3, 1);

    @Autowired private ProductService products;
    @Autowired private StockMovementService movements;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockRevaluationService revaluations;
    @Autowired private KardexService kardex;
    @Autowired private InventoryGrpcMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    private UUID ink;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, products, product_sku_counters, processed_stock_movements, stock_movements,"
            + " stock_reservations, stock_adjustments, stock_adjustment_lines, stock_adjustment_sequences, stock_revaluations,"
            + " stock_revaluation_sequences, outbox_events CASCADE");
        ink = products.create(withCost(tracked(10, "Tinta", "TIN-1", "0", "1"), "10.00"), ACTOR).getId();
    }

    @AfterEach
    void theHistoryAddsUp() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    /** Golden case of rounding, with the balances. */
    @Test
    void theBalanceFollowsEachMovement() {
        buy(ink, "3", "100.00", MARCH);
        for (int day = 1; day <= 3; day++) sell(ink, "1", MARCH.plusDays(day));

        var all = kardex.getPage(query(null, null, null, null, 0, 20));
        assertEquals(List.of("2026-03-01 PURCHASE 3 100.00 = 3 100.00", "2026-03-02 SALE -1 -33.33 = 2 66.67",
            "2026-03-03 SALE -1 -33.34 = 1 33.33", "2026-03-04 SALE -1 -33.33 = 0 0.00"), rows(all));
        assertEquals("0 0.00", balance(all.opening()));
        assertEquals("0 0.00", balance(all.closing()));

        var range = kardex.getPage(query(null, MARCH.plusDays(1), MARCH.plusDays(2), null, 1, 1));
        assertEquals(List.of("2026-03-03 SALE -1 -33.34 = 1 33.33"), rows(range));
        assertEquals(2, range.page().totalElements());
        assertEquals("3 100.00", balance(range.opening()));
        assertEquals("1 33.33", balance(range.closing()));

        // The kind hides rows, not units.
        assertEquals(List.of("2026-03-04 SALE -1 -33.33 = 0 0.00"),
            rows(kardex.getPage(query(null, MARCH.plusDays(3), null, StockMovementKind.SALE, 0, 20))));
        assertEquals(0, kardex.getPage(query(null, null, null, StockMovementKind.ADJUSTMENT, 0, 20)).page()
            .totalElements());
    }

    /** It goes in its date without changing what was already posted. */
    @Test
    void aLateDocumentTakesItsPlaceByDate() {
        buy(ink, "2", "20.00", MARCH.plusDays(9));
        buy(ink, "2", "40.00", MARCH);
        assertEquals(List.of("2026-03-01 PURCHASE 2 40.00 = 2 40.00", "2026-03-10 PURCHASE 2 20.00 = 4 60.00"),
            rows(kardex.getPage(query(null, null, null, null, 0, 20))));
    }

    @Test
    void aWarehouseHasItsUnitsButNotAValueOfItsOwn() {
        UUID other = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        buy(ink, "2", "20.00", MARCH);
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, MARCH, new Line(ink, dec("5"), other, dec("50.00"))));

        var only = kardex.getPage(query(other, null, null, null, 0, 20));
        assertEquals(List.of("2026-03-01 PURCHASE 5 50.00 = 5 null"), rows(only));
        assertEquals("ALM-02", only.page().items().getFirst().warehouseCode());
        assertEquals("5 null", balance(only.closing()));
    }

    @Test
    void anotherCompanyCannotReadIt() {
        for (var id : List.of(ink, UUID.randomUUID())) {
            var query = new KardexQuery(20, id, null, null, null, null, 0, 20);
            assertThrows(ServiceException.class, () -> kardex.getPage(query));
            assertThrows(ServiceException.class, () -> kardex.getAllEntries(query));
        }
    }

    @Test
    void theFileHasTheTextsOfTheReaderAndNoCostsForWhoCannotSeeThem() {
        buy(ink, "3", "100.00", MARCH);
        sell(ink, "5", MARCH);
        var all = kardex.getAllEntries(query(null, null, null, null, 0, 20));

        var spanish = csv(all, "es-DO");
        assertTrue(spanish.getFirst().endsWith("\"Faltó\";\"Notas\";\"Costo unitario\";\"Valor\";\"Diferencia de costo\";\"Valor de las existencias\""));
        assertEquals("\"\";\"Saldo anterior\";\"\";\"\";\"\";\"\";\"\";\"0\";\"\";\"\";\"\";\"\";\"\";\"0.00\"", spanish.get(1));
        assertEquals("\"2026-03-01\";\"Venta facturada\";\"DOC-1\";\"\";\"ALM-01\";\"\";\"3\";\"0\";\"2\";\"\";\"33.333333\";\"-100.00\";\"\";\"0.00\"",
            spanish.get(3));

        var english = csv(all.withoutCosts(), "en-US");
        assertEquals("\uFEFF\"Date\";\"Movement\";\"Document\";\"Part\";\"Warehouse\";\"In\";\"Out\";\"Stock\";\"Missing\";\"Notes\"", english.getFirst());
        assertEquals("\"2026-03-01\";\"Purchase received\";\"DOC-1\";\"\";\"ALM-01\";\"3\";\"\";\"3\";\"\";\"\"", english.get(2));
    }

    /** One event per document, and none for a redelivery or for what moved nothing. */
    @Test
    void eachDocumentIsPublishedOnceForTheAccounting() {
        UUID paper = products.create(withCost(tracked(10, "Papel", "PAP-1", "4", "1"), "2.50"), ACTOR).getId();
        assertEquals("INITIAL [4 10.00]", describe(events().getFirst()));
        jdbc.update("DELETE FROM outbox_events");

        var purchase = movement(SourceType.PURCHASE, Direction.IN, MARCH, new Line(ink, dec("3"), null, dec("100.00")),
            new Line(paper, dec("4"), null, dec("20.00")));
        movements.apply(purchase);
        movements.apply(purchase);
        var event = events().getFirst();
        assertEquals(1, events().size());
        assertEquals(purchase.source().documentId(), event.data().documentId());
        assertEquals(MARCH, event.data().documentDate());
        assertEquals(10, event.data().companyId());
        assertEquals(List.of(SystemCategory.TECHNOLOGY.idFor(10)),
            event.data().lines().stream().map(StockValuedEvent.Line::categoryId).distinct().toList());
        assertEquals(jdbc.queryForList("SELECT id FROM stock_movements WHERE document_id = ? ORDER BY id", Long.class,
            purchase.source().documentId()), event.data().lines().stream().map(StockValuedEvent.Line::movementId).toList());
        assertEquals("10", jdbc.queryForObject("SELECT DISTINCT partition_key FROM outbox_events WHERE event_type = ?", String.class,
            StockValuedEvent.EVENT_TYPE));
        jdbc.update("DELETE FROM outbox_events");

        adjustments.adjust(new AdjustStockCommand(10, null, UUID.randomUUID(), StockAdjustmentReason.COUNT, null,
            List.of(new AdjustStockCommand.Line(ink, dec("3"), dec("0")), new AdjustStockCommand.Line(paper, dec("8"), dec("8")))), ACTOR);
        assertEquals(List.of("ADJUSTMENT [-3 -100.00]"), events().stream().map(KardexIntegrationTest::describe).toList());

        sell(ink, "1", MARCH); // there is none left: nothing moves
        assertEquals(1, events().size());
    }

    @Test
    void aRevaluationChangesTheValueAndKeepsWhoAndWhy() {
        UUID other = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        buy(ink, "2", "20.00", MARCH);
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, MARCH, new Line(ink, dec("1"), other, dec("10.00"))));
        jdbc.update("DELETE FROM outbox_events");
        long version = products.get(10, ink).getVersion();

        UUID key = UUID.randomUUID();
        var done = revaluations.revalue(new RevalueStockCommand(10, key, ink, dec("12.50"), "Costo mal escrito"), ACTOR);
        assertEquals("REV-000001 10.000000 12.500000 30.00 37.50", String.join(" ", done.number(), done.previousUnitCost().toString(),
            done.unitCost().setScale(6).toString(), done.previousValue().toString(), done.value().toString()));
        var again = revaluations.revalue(new RevalueStockCommand(10, key, ink, dec("99.00"), "x"), ACTOR);
        assertEquals(done.id(), again.id());
        assertEquals(0, again.value().compareTo(dec("37.50")));

        assertEquals("3.0000 37.50 12.500000", jdbc.queryForObject(
            "SELECT concat_ws(' ', current_stock, inventory_value, average_cost) FROM products WHERE id = ?", String.class, ink));
        assertTrue(products.get(10, ink).getVersion() > version);
        assertEquals(ACTOR, jdbc.queryForObject("SELECT created_by FROM stock_revaluations", UUID.class));
        var event = events().getFirst();
        assertEquals(1, events().size());
        assertEquals(done.id(), event.data().documentId());
        assertEquals(0, event.data().lines().stream().map(StockValuedEvent.Line::value).reduce(dec("0"), java.math.BigDecimal::add)
            .compareTo(dec("7.50")));
        var last = kardex.getPage(query(null, null, null, StockMovementKind.REVALUATION, 0, 20));
        assertEquals(2, last.page().totalElements());
        assertEquals("Costo mal escrito", last.page().items().getFirst().notes());
        assertEquals("3 37.50", balance(last.closing()));
    }

    @Test
    void onlyWhatHasStockIsRevaluedAndOnlyIfItChanges() {
        assertEquals("unitCost: revaluationNoStock", rejected(10, ink, "5.00"));
        buy(ink, "2", "20.00", MARCH);
        assertEquals("unitCost: revaluationNoChange", rejected(10, ink, "10.00"));
        assertEquals("productId: stockNotTracked", rejected(20, ink, "5.00"));
        assertEquals("productId: stockNotTracked", rejected(10, UUID.randomUUID(), "5.00"));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM stock_revaluations", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM stock_movements WHERE kind = 'REVALUATION'", Integer.class));
    }

    private String rejected(long companyId, UUID productId, String cost) {
        return assertThrows(ServiceException.class, () -> revaluations.revalue(
            new RevalueStockCommand(companyId, UUID.randomUUID(), productId, dec(cost), "Error"), ACTOR)).getMessage();
    }

    private void buy(UUID productId, String quantity, String cost, LocalDate date) {
        movements.apply(movement(SourceType.PURCHASE, Direction.IN, date, new Line(productId, dec(quantity), null, dec(cost))));
    }

    private void sell(UUID productId, String quantity, LocalDate date) {
        movements.apply(movement(SourceType.SALES_INVOICE, Direction.OUT, date, new Line(productId, dec(quantity))));
    }

    private static StockMovementEvent movement(SourceType type, Direction direction, LocalDate date, Line... lines) {
        return StockMovementEvent.of(Instant.now(), 10, new Source(type, UUID.randomUUID(), "DOC-1"), direction, List.of(lines))
            .datedOn(date);
    }

    private KardexQuery query(UUID warehouseId, LocalDate from, LocalDate to, StockMovementKind kind, int page, int size) {
        return new KardexQuery(10, ink, warehouseId, from, to, kind, page, size);
    }

    private static List<String> rows(Kardex kardex) {
        return kardex.page().items().stream()
            .map(entry -> String.join(" ", entry.date().toString(), entry.kind().name(),
            plain(entry.quantity()), entry.value().toString(), "=", balance(entry.balance()))).toList();
    }

    private static String balance(Kardex.Balance balance) {
        return plain(balance.quantity()) + " " + balance.value();
    }

    private static String plain(java.math.BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private List<String> csv(Kardex kardex, String language) {
        return List.of(mapper.toExport(kardex, language).getContent().toStringUtf8().split("\r\n"));
    }

    private List<StockValuedEvent> events() {
        return jdbc.queryForList("SELECT payload::text FROM outbox_events WHERE topic = 'inventory.valued-movements.v1'"
            + " ORDER BY created_at", String.class).stream().map(json -> JSON.readValue(json, StockValuedEvent.class)).toList();
    }

    private static String describe(StockValuedEvent event) {
        return event.data().kind() + " " + event.data().lines().stream()
            .map(line -> plain(line.quantity()) + " " + line.value().setScale(2)).toList();
    }
}
