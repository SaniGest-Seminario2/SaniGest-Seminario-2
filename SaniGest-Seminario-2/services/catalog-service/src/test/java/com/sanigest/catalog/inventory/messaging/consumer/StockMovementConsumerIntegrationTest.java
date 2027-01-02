package com.sanigest.catalog.inventory.messaging.consumer;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.service.StockMovementService;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import tools.jackson.databind.json.JsonMapper;

/** Kafka records (without a broker) applied to real products in PostgreSQL. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class StockMovementConsumerIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final AtomicLong OFFSETS = new AtomicLong();

    @Autowired private ProductService products;
    @Autowired private StockMovementService service;
    @Autowired private JdbcTemplate jdbc;

    private StockMovementConsumer consumer;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, stock_reservations, stock_adjustments, stock_adjustment_lines, products, product_sku_counters, processed_stock_movements, rejected_stock_messages,"
            + " stock_movements CASCADE");
        consumer = new StockMovementConsumer(mock(MessagingService.class), service, StockMovementEvent.DEFAULT_TOPIC,
            ConsumerOptions.defaults());
    }

    @AfterEach
    void theTotalIsTheSumOfTheWarehouses() {
        StockChecks.assertTotalsMatchLevels(jdbc);
        StockChecks.assertHistoryAddsUp(jdbc);
    }

    @Test
    void purchaseAddsAndInvoiceSubtractsStockOncePerEvent() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();

        var purchase = movement(10, SourceType.PURCHASE, Direction.IN, new Line(ink, new BigDecimal("3")));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(purchase)); // redelivery: it does not add again
        assertEquals(0, stock(ink).compareTo(new BigDecimal("8")));

        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT,
            new Line(ink, new BigDecimal("2.5")))));
        assertEquals(0, stock(ink).compareTo(new BigDecimal("5.5")));
        assertEquals(2, count("processed_stock_movements"));
    }

    /** "Historial" tab: creation, received purchase and invoice, from most recent to oldest. */
    @Test
    void theHistoryRecordsEveryChangeOnceWithTheResultingStock() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();
        var purchase = movement(10, SourceType.PURCHASE, Direction.IN, new Line(ink, new BigDecimal("3")));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT, new Line(ink, BigDecimal.TEN))));

        var page = service.listHistory(new StockMovementQuery(10, ink, 0, 2));
        assertEquals(3, page.totalElements());
        assertEquals(2, page.totalPages());
        var sale = page.items().getFirst();
        assertEquals(StockMovementKind.SALE, sale.kind());
        // There were 8: that is what moved, and it says what was missing.
        assertEquals(0, sale.quantity().compareTo(new BigDecimal("-8")));
        assertEquals(0, sale.missing().compareTo(new BigDecimal("2")));
        assertEquals(0, sale.stockAfter().signum());
        var received = page.items().get(1);
        assertEquals(StockMovementKind.PURCHASE, received.kind());
        assertEquals(purchase.source().documentId(), received.documentId());
        assertEquals("DOC-1", received.documentNumber());
        assertEquals(0, received.stockAfter().compareTo(new BigDecimal("8")));

        var initial = service.listHistory(new StockMovementQuery(10, ink, 1, 2)).items().getFirst();
        assertEquals(StockMovementKind.INITIAL, initial.kind());
        assertNull(initial.documentId());

        assertThrows(ServiceException.class, () -> service.listHistory(new StockMovementQuery(20, ink, 0, 20)));
    }

    @Test
    void skipsUntrackedProductsAndProductsOfOtherCompanies() {
        UUID tracked = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();
        UUID untracked = products.create(untracked(10, "Folleto", "FOL-1"), ACTOR).getId();
        UUID otherCompany = products.create(tracked(20, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();

        consumer.onRecord(record(movement(10, SourceType.PURCHASE, Direction.IN,
            new Line(tracked, BigDecimal.ONE), new Line(untracked, BigDecimal.ONE),
            new Line(otherCompany, BigDecimal.ONE), new Line(UUID.randomUUID(), BigDecimal.ONE))));

        assertEquals(0, stock(tracked).compareTo(new BigDecimal("6")));
        assertNull(stock(untracked));
        assertEquals(0, stock(otherCompany).compareTo(new BigDecimal("5")));
        assertEquals(Map.of("applied_lines", 1, "skipped_lines", 3, "clamped_lines", 0),
            jdbc.queryForMap("SELECT applied_lines, skipped_lines, clamped_lines FROM processed_stock_movements"));
    }

    @Test
    void sellingMoreThanAvailableLeavesZeroAndIsRecorded() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "2", "1"), ACTOR).getId();

        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT,
            new Line(ink, new BigDecimal("5")))));

        assertEquals(0, stock(ink).signum());
        assertEquals(1, jdbc.queryForObject("SELECT clamped_lines FROM processed_stock_movements", Integer.class));
    }

    /** Golden case "Moving average", through the events. */
    @Test
    void theStockIsWorthTheMovingAverage() {
        UUID laptop = products.create(withCost(tracked(10, "Laptop", "LAP-1", "0", "1"), "35000.00"), ACTOR).getId();
        UUID other = products.create(tracked(20, "Laptop", "LAP-1", "5", "1"), ACTOR).getId();
        consumer.onRecord(record(purchase(laptop, "30", "1050000.00")));
        consumer.onRecord(record(purchase(laptop, "20", "720000.00")));
        var sale = movement(10, SourceType.SALES_INVOICE, Direction.OUT, new Line(laptop, new BigDecimal("3")))
            .datedOn(LocalDate.of(2026, 3, 1));
        consumer.onRecord(record(sale));
        consumer.onRecord(record(sale));

        assertEquals("47.0000 1663800.00 35400.000000", worth(laptop));
        assertEquals("SALE -106200.00 35400.000000 2026-03-01", last(laptop));
        assertEquals("5.0000 4250.00 850.000000", worth(other));

        // The cost of the record is for the next prices: the stock keeps its value.
        var current = products.get(10, laptop);
        products.update(new UpdateProductCommand(laptop, current.getVersion(),
            withCost(tracked(10, "Laptop", "LAP-1", null, "1"), "99000.00")), ACTOR);
        assertEquals("47.0000 1663800.00 35400.000000", worth(laptop));
    }

    @Test
    void aReturnGoesInAtTheCostOfItsSaleAndOneToTheSupplierGoesOutAtTheAverage() {
        UUID ink = products.create(withCost(tracked(10, "Tinta", "TIN-1", "3", "1"), "10.00"), ACTOR).getId();
        var sale = movement(10, SourceType.SALES_INVOICE, Direction.OUT, new Line(ink, new BigDecimal("2")));
        consumer.onRecord(record(sale));
        consumer.onRecord(record(purchase(ink, "1", "50.00")));
        assertEquals("2.0000 60.00 30.000000", worth(ink));

        UUID note = UUID.randomUUID();
        var back = StockMovementEvent.ofPart(Instant.now(), 10, sale.source(), note, "NC-1", Direction.IN,
            List.of(new Line(ink, BigDecimal.ONE)));
        consumer.onRecord(record(back));
        consumer.onRecord(record(back));
        assertEquals("3.0000 70.00 23.333333", worth(ink));
        assertEquals("CUSTOMER_RETURN 10.00 10.000000", last(ink).substring(0, 31));
        assertEquals(note + " NC-1", jdbc.queryForObject(
            "SELECT part_id || ' ' || part_number FROM stock_movements WHERE kind = 'CUSTOMER_RETURN'", String.class));

        consumer.onRecord(record(movement(10, SourceType.PURCHASE, Direction.OUT, new Line(ink, BigDecimal.ONE))));
        assertEquals("2.0000 46.67 23.335000", worth(ink));
        assertTrue(last(ink).startsWith("SUPPLIER_RETURN -23.33 "));
    }

    /** What was sold without having it is charged at the last average, and later at what it really cost. */
    @Test
    void theDifferenceOfWhatWasOwedIsNotStock() {
        UUID ink = products.create(withCost(tracked(10, "Tinta", "TIN-1", "1", "1"), "10.00"), ACTOR).getId();
        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT, new Line(ink, new BigDecimal("3")))
            .allowingNegative(true)));
        assertEquals("-2.0000 -20.00 10.000000", worth(ink));
        consumer.onRecord(record(purchase(ink, "5", "60.00")));
        assertEquals("3.0000 36.00 12.000000", worth(ink));
        assertEquals("4.00", jdbc.queryForObject("SELECT cost_difference FROM stock_movements WHERE kind = 'PURCHASE'",
            String.class));
    }

    @Test
    void invalidMessagesAreQuarantinedWithoutTouchingStock() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();
        var valid = movement(10, SourceType.PURCHASE, Direction.IN, new Line(ink, BigDecimal.ONE));
        String json = JSON.writeValueAsString(valid);

        consumer.onRecord(raw("{no es json", null));
        consumer.onRecord(raw(json.replace("\"IN\"", "\"SIDEWAYS\""), valid.id()));
        consumer.onRecord(raw(json.replace(StockMovementEvent.EVENT_TYPE, "inventory.other"), valid.id()));
        consumer.onRecord(raw(json, UUID.randomUUID().toString()));
        consumer.onRecord(raw(null, null));

        assertEquals(0, stock(ink).compareTo(new BigDecimal("5")));
        assertEquals(List.of("INVALID_PAYLOAD", "INVALID_PAYLOAD", "UNSUPPORTED_EVENT_TYPE", "EVENT_ID_MISMATCH",
            "TOMBSTONE"), jdbc.queryForList("SELECT reason FROM rejected_stock_messages ORDER BY kafka_offset",
            String.class));
        assertEquals(0, count("processed_stock_movements"));
    }

    private static StockMovementEvent movement(long companyId, SourceType type, Direction direction, Line... lines) {
        return StockMovementEvent.of(Instant.now(), companyId, new Source(type, UUID.randomUUID(), "DOC-1"), direction,
            List.of(lines));
    }

    /** @param cost of all the units */
    private static StockMovementEvent purchase(UUID productId, String quantity, String cost) {
        return movement(10, SourceType.PURCHASE, Direction.IN,
            new Line(productId, new BigDecimal(quantity), null, new BigDecimal(cost)));
    }

    /** Units, value and average. */
    private String worth(UUID productId) {
        return jdbc.queryForObject("SELECT concat_ws(' ', current_stock, inventory_value, average_cost) FROM products"
            + " WHERE id = ?", String.class, productId);
    }

    /** Last movement: kind, value, unit cost and date. */
    private String last(UUID productId) {
        return jdbc.queryForObject("SELECT concat_ws(' ', kind, value, unit_cost, document_date) FROM stock_movements"
            + " WHERE product_id = ? ORDER BY id DESC LIMIT 1", String.class, productId);
    }

    private static IncomingRecord record(StockMovementEvent event) {
        return raw(JSON.writeValueAsString(event), event.id());
    }

    private static IncomingRecord raw(String value, String eventId) {
        return new IncomingRecord(StockMovementEvent.DEFAULT_TOPIC, 0, OFFSETS.incrementAndGet(), "10", value,
            Instant.now(), eventId == null ? Map.of() : Map.of(MessagingService.EVENT_ID_HEADER, eventId));
    }

    private BigDecimal stock(UUID productId) {
        return jdbc.queryForObject("SELECT current_stock FROM products WHERE id = ?", BigDecimal.class, productId);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}
