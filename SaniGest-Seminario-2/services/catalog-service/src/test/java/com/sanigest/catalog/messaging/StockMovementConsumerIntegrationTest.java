package com.sanigest.catalog.messaging;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.dtos.StockMovementQuery;
import com.sanigest.catalog.enums.StockMovementKind;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.service.StockMovementService;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;
import com.sanigest.errors.ServiceException;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.IncomingRecord;
import com.sanigest.messaging.kafka.contract.MessagingService;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import tools.jackson.databind.json.JsonMapper;

/** Registros Kafka (sin broker) aplicados a productos reales en PostgreSQL. */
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
        jdbc.update("TRUNCATE products, product_sku_counters, processed_stock_movements, rejected_stock_messages,"
            + " stock_movements");
        consumer = new StockMovementConsumer(mock(MessagingService.class), service, StockMovementEvent.DEFAULT_TOPIC,
            ConsumerOptions.defaults());
    }

    @Test
    void purchaseAddsAndInvoiceSubtractsStockOncePerEvent() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();

        var purchase = movement(10, SourceType.PURCHASE, Direction.IN, new Line(ink, new BigDecimal("3")));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(purchase)); // reentrega: no vuelve a sumar
        assertEquals(0, stock(ink).compareTo(new BigDecimal("8")));

        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT,
            new Line(ink, new BigDecimal("2.5")))));
        assertEquals(0, stock(ink).compareTo(new BigDecimal("5.5")));
        assertEquals(2, count("processed_stock_movements"));
    }

    /** Pestaña "Historial": alta, compra recibida y factura, de lo más reciente a lo más antiguo. */
    @Test
    void theHistoryRecordsEveryChangeOnceWithTheResultingStock() {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();
        var purchase = movement(10, SourceType.PURCHASE, Direction.IN, new Line(ink, new BigDecimal("3")));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(purchase));
        consumer.onRecord(record(movement(10, SourceType.SALES_INVOICE, Direction.OUT, new Line(ink, BigDecimal.TEN))));

        var page = products.movements(new StockMovementQuery(10, ink, 0, 2));
        assertEquals(3, page.totalElements());
        assertEquals(2, page.totalPages());
        var sale = page.items().getFirst();
        assertEquals(StockMovementKind.SALES_INVOICE, sale.kind());
        assertEquals(0, sale.quantity().compareTo(new BigDecimal("-10")));
        assertEquals(0, sale.stockAfter().signum()); // había 8: no queda en negativo
        var received = page.items().get(1);
        assertEquals(StockMovementKind.PURCHASE, received.kind());
        assertEquals(purchase.source().documentId(), received.documentId());
        assertEquals("DOC-1", received.documentNumber());
        assertEquals(0, received.stockAfter().compareTo(new BigDecimal("8")));

        var initial = products.movements(new StockMovementQuery(10, ink, 1, 2)).items().getFirst();
        assertEquals(StockMovementKind.INITIAL, initial.kind());
        assertNull(initial.documentId());

        assertThrows(ServiceException.class, () -> products.movements(new StockMovementQuery(20, ink, 0, 20)));
    }

    /** Los productos anteriores al historial parten de sus existencias, una sola vez aunque el servicio reinicie. */
    @Test
    void productsOlderThanTheHistoryGetOneOpeningMovement() throws Exception {
        UUID ink = products.create(tracked(10, "Tinta", "TIN-1", "5", "1"), ACTOR).getId();
        jdbc.update("TRUNCATE stock_movements");
        for (int start = 0; start < 2; start++) {
            try (var connection = jdbc.getDataSource().getConnection()) {
                ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/stock-history.sql"));
            }
        }
        var page = products.movements(new StockMovementQuery(10, ink, 0, 20));
        assertEquals(1, page.totalElements());
        assertEquals(StockMovementKind.OPENING, page.items().getFirst().kind());
        assertEquals(0, page.items().getFirst().stockAfter().compareTo(new BigDecimal("5")));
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
