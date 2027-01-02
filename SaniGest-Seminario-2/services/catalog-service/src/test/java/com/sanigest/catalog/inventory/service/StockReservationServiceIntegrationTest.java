package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.config.PostgreSqlTestConfig;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.catalog.support.StockChecks;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.Source;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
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
class StockReservationServiceIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private ProductService products;
    @Autowired private StockReservationService reservations;
    @Autowired private StockMovementService movements;
    @Autowired private JdbcTemplate jdbc;

    private UUID ink;

    @BeforeEach
    void setUp() {
        jdbc.update("TRUNCATE warehouses, stock_levels, stock_adjustments, stock_adjustment_lines, products, product_sku_counters, processed_stock_movements, stock_movements,"
            + " stock_reservations CASCADE");
        ink = products.create(tracked(10, "Tinta", "TIN-1", "3", "1"), ACTOR).getId();
    }

    @AfterEach
    void theTotalIsTheSumOfTheWarehouses() {
        StockChecks.assertTotalsMatchLevels(jdbc);
    }

    /** Units of another warehouse are neither available nor taken by its reservations. */
    @Test
    void onlyTheUnitsAndReservationsOfTheWarehouseCount() {
        UUID other = StockChecks.addWarehouse(jdbc, 10, "ALM-02", "Sucursal");
        StockChecks.enter(jdbc, ink, other, "15");
        jdbc.update("INSERT INTO stock_reservations (reservation_id, company_id, product_id, warehouse_id, quantity, expires_at)"
            + " VALUES (gen_random_uuid(), 10, ?, ?, 15, now() + interval '1 hour')", ink, other);
        assertEquals(0, stock().compareTo(new BigDecimal("18")));

        assertEquals(0, reserve(UUID.randomUUID(), "4").get(ink).compareTo(new BigDecimal("3")));
        var event = sale("3");
        assertTrue(reserve(event.eventId(), "3").isEmpty());

        movements.apply(event);
        assertEquals(0, stock().compareTo(new BigDecimal("15")));
        assertEquals(0, StockChecks.onHand(jdbc, ink, other).compareTo(new BigDecimal("15")));
    }

    @Test
    void simultaneousSalesNeverReserveMoreThanTheStock() throws Exception {
        assertEquals(3, simultaneously(10, () -> reserve(UUID.randomUUID(), "1").isEmpty()));
        assertEquals(3, count());
    }

    /** Two invoices with the same products in reverse order do not deadlock each other. */
    @Test
    void oppositeProductOrderDoesNotDeadlock() throws Exception {
        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "3", "1"), ACTOR).getId();
        var one = BigDecimal.ONE;
        assertEquals(3, simultaneously(10, () -> {
            var quantities = new java.util.LinkedHashMap<UUID, BigDecimal>();
            boolean first = java.util.concurrent.ThreadLocalRandom.current().nextBoolean();
            quantities.put(first ? ink : paper, one);
            quantities.put(first ? paper : ink, one);
            return reservations.reserve(new StockReservation(10, null, UUID.randomUUID(), quantities), false).isEmpty();
        }));
    }

    @Test
    void retriesWithTheSameIdShareOneReservation() throws Exception {
        UUID id = UUID.randomUUID();
        assertEquals(10, simultaneously(10, () -> {
            try {
                return reserve(id, "3").isEmpty();
            } catch (RuntimeException exception) {
                return false;
            }
        }));
        assertEquals(1, count());
    }

    @Test
    void reportsWhatIsAvailableAndReservesNothingWhenOneProductFallsShort() {
        UUID paper = products.create(tracked(10, "Papel", "PAP-1", "50", "1"), ACTOR).getId();
        reserve(UUID.randomUUID(), "2");

        var shortages = StockChecks.byProduct(reservations.reserve(new StockReservation(10, null, UUID.randomUUID(),
            Map.of(ink, new BigDecimal("2"), paper, BigDecimal.ONE)), false));

        assertEquals(java.util.Set.of(ink), shortages.keySet());
        assertEquals(0, shortages.get(ink).compareTo(BigDecimal.ONE));
        assertEquals(1, count());
    }

    @Test
    void theMovementConsumesItsReservationAndALateRetryDoesNotReserveAgain() {
        var event = sale("2");
        reserve(event.eventId(), "2");
        assertEquals(0, stock().compareTo(new BigDecimal("3"))); // reserving does not change the stock

        movements.apply(event);
        assertEquals(0, stock().compareTo(BigDecimal.ONE));
        assertEquals(0, count());

        assertTrue(reserve(event.eventId(), "2").isEmpty());
        assertEquals(0, count());
        assertTrue(reserve(UUID.randomUUID(), "1").isEmpty());
    }

    @Test
    void releasedOrExpiredReservationsStopCounting() {
        UUID id = UUID.randomUUID();
        reserve(id, "3");
        reservations.release(20, id); // another company cannot release it
        assertFalse(reserve(UUID.randomUUID(), "1").isEmpty());
        reservations.release(10, id);
        assertTrue(reserve(UUID.randomUUID(), "3").isEmpty());

        jdbc.update("UPDATE stock_reservations SET expires_at = now() - interval '1 second'");
        assertTrue(reserve(UUID.randomUUID(), "3").isEmpty());
    }

    @Test
    void untrackedAndForeignProductsAreNotLimited() {
        UUID untracked = products.create(untracked(10, "Folleto", "FOL-1"), ACTOR).getId();
        UUID foreign = products.create(tracked(20, "Tinta", "TIN-1", "1", "1"), ACTOR).getId();
        assertTrue(reservations.reserve(new StockReservation(10, null, UUID.randomUUID(),
            Map.of(untracked, BigDecimal.TEN, foreign, BigDecimal.TEN)), false).isEmpty());
        assertEquals(0, count());
    }

    private Map<UUID, BigDecimal> reserve(UUID id, String quantity) {
        return StockChecks.byProduct(reservations.reserve(new StockReservation(10, null, id, Map.of(ink, new BigDecimal(quantity))), false));
    }

    private StockMovementEvent sale(String quantity) {
        return StockMovementEvent.of(Instant.now(), 10, new Source(SourceType.SALES_INVOICE, UUID.randomUUID(), "FAC-1"),
            Direction.OUT, List.of(new Line(ink, new BigDecimal(quantity))));
    }

    /** @return how many of {@code n} simultaneous runs returned {@code true} */
    private static long simultaneously(int attempts, Callable<Boolean> action) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(attempts)) {
            var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return action.call();
                }));
            }
            start.countDown();
            long accepted = 0;
            for (var result : results) {
                if (result.get()) accepted++;
            }
            return accepted;
        }
    }

    private BigDecimal stock() {
        return jdbc.queryForObject("SELECT current_stock FROM products WHERE id = ?", BigDecimal.class, ink);
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM stock_reservations", Integer.class);
    }
}
