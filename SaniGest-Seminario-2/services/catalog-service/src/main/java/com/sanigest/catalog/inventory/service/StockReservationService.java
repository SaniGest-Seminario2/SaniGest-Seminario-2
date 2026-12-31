package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.repository.StockLevels;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sets stock aside before issuing an invoice, so that two simultaneous issues do not sell the same units.
 * <ul>
 *   <li>It locks the products in id order, same as {@link StockMovementService}: a product's reservations and movements
 *       are applied one at a time and without deadlocks.</li>
 *   <li>Available = units in the invoice's warehouse − reservations there that have not expired. The units do not change
 *       until the movement arrives, which deletes the reservation in its same transaction.</li>
 *   <li>The {@code ttl} only matters if Billing could neither issue nor release (a crash halfway). It must exceed
 *   Kafka's tolerable
 *       delay: a reservation that expires before its movement allows overselling again.</li>
 * </ul>
 */
@Service
public class StockReservationService {

    private final JdbcClient jdbc;
    private final StockLevels levels;
    private final WarehouseService warehouses;
    private final Duration ttl;

    public StockReservationService(JdbcClient jdbc, StockLevels levels, WarehouseService warehouses,
            @Value("${catalog.stock-reservation.ttl:24h}") Duration ttl) {
        this.jdbc = jdbc;
        this.levels = levels;
        this.warehouses = warehouses;
        this.ttl = ttl;
    }

    /**
     * All or nothing. Products that do not track stock or do not belong to the company are skipped, as in the
     * movement.
     *
     * @param allowNegative the company sells what it does not have: nothing falls short
     * @return what is available of each product that falls short; empty if it was reserved
     */
    @Transactional
    public Map<UUID, BigDecimal> reserve(StockReservation reservation, boolean allowNegative) {
        UUID warehouseId = warehouses.resolve(reservation.companyId(), reservation.warehouseId());
        var stocks = new LinkedHashMap<UUID, BigDecimal>();
        new TreeMap<>(reservation.quantities()).keySet().forEach(productId ->
            levels.lock(reservation.companyId(), productId, warehouseId).ifPresent(stock -> stocks.put(productId, stock)));

        // With the products locked: a late retry does not set aside again what its movement already deducted.
        if (alreadyApplied(reservation.id())) {
            return Map.of();
        }
        release(reservation.companyId(), reservation.id());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        var shortages = new LinkedHashMap<UUID, BigDecimal>();
        stocks.forEach((productId, stock) -> {
            jdbc.sql("DELETE FROM stock_reservations WHERE product_id = :id AND expires_at <= :now")
                .param("id", productId).param("now", now).update();
            BigDecimal reserved = reserved(productId, warehouseId, now);
            BigDecimal available = stock.subtract(reserved).max(BigDecimal.ZERO);
            if (!allowNegative && reservation.quantities().get(productId).compareTo(available) > 0) {
                shortages.put(productId, available);
            }
        });
        if (shortages.isEmpty()) {
            stocks.keySet().forEach(productId -> jdbc.sql("""
                    INSERT INTO stock_reservations (reservation_id, company_id, product_id, warehouse_id, quantity,
                                                    expires_at)
                    VALUES (:id, :companyId, :productId, :warehouseId, :quantity, :expiresAt)
                    """)
                .param("id", reservation.id())
                .param("companyId", reservation.companyId())
                .param("productId", productId)
                .param("warehouseId", warehouseId)
                .param("quantity", reservation.quantities().get(productId))
                .param("expiresAt", now.plus(ttl))
                .update());
        }
        return shortages;
    }

    /** Units of a warehouse that invoices in progress set aside. With the product locked, nobody sets more aside. */
    BigDecimal reserved(UUID productId, UUID warehouseId, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(quantity), 0) FROM stock_reservations
                WHERE product_id = :id AND warehouse_id = :warehouseId AND expires_at > :now
                """)
            .param("id", productId).param("warehouseId", warehouseId).param("now", now).query(BigDecimal.class).single();
    }

    /** Idempotent: releasing a reservation that does not exist does nothing. */
    @Transactional
    public void release(long companyId, UUID reservationId) {
        jdbc.sql("DELETE FROM stock_reservations WHERE reservation_id = :id AND company_id = :companyId")
            .param("id", reservationId).param("companyId", companyId).update();
    }

    private boolean alreadyApplied(UUID eventId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM processed_stock_movements WHERE event_id = :id)")
            .param("id", eventId).query(Boolean.class).single();
    }
}
