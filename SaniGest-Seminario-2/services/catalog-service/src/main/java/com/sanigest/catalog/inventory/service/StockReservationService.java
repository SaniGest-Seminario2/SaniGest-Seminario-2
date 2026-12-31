package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.LotStock;
import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.dtos.StockShortage;
import com.sanigest.catalog.inventory.policy.BusinessDay;
import com.sanigest.catalog.inventory.policy.LotAllocation;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.StockLots;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
 *   <li>Of a product controlled by lot, only what has not expired is available, and what expires first is set aside. It cannot be
 *       sold without having it, even if the company allows it for the rest. The lots the invoice chose go first.</li>
 *   <li>The {@code ttl} only matters if Billing could neither issue nor release (a crash halfway). It must exceed
 *   Kafka's tolerable
 *       delay: a reservation that expires before its movement allows overselling again.</li>
 * </ul>
 */
@Service
public class StockReservationService {

    private final JdbcClient jdbc;
    private final StockLevels levels;
    private final StockLots lots;
    private final WarehouseService warehouses;
    private final Duration ttl;

    public StockReservationService(JdbcClient jdbc, StockLevels levels, StockLots lots, WarehouseService warehouses,
            @Value("${catalog.stock-reservation.ttl:24h}") Duration ttl) {
        this.jdbc = jdbc;
        this.levels = levels;
        this.lots = lots;
        this.warehouses = warehouses;
        this.ttl = ttl;
    }

    /**
     * All or nothing. Products that do not track stock or do not belong to the company are skipped, as in the
     * movement.
     *
     * @param allowNegative the company sells what it does not have: nothing falls short, except by lot
     * @return the lots chosen and the products that fall short; empty if it was reserved
     */
    @Transactional
    public List<StockShortage> reserve(StockReservation reservation, boolean allowNegative) {
        UUID warehouseId = warehouses.resolve(reservation.companyId(), reservation.warehouseId());
        var stocks = new LinkedHashMap<UUID, BigDecimal>();
        new TreeMap<>(reservation.quantities()).keySet().forEach(productId ->
            levels.lock(reservation.companyId(), productId, warehouseId).ifPresent(stock -> stocks.put(productId, stock)));

        // With the products locked: a late retry does not set aside again what its movement already deducted.
        if (alreadyApplied(reservation.id())) {
            return List.of();
        }
        release(reservation.companyId(), reservation.id());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        var shortages = new ArrayList<StockShortage>();
        stocks.forEach((productId, stock) -> {
            jdbc.sql("DELETE FROM stock_reservations WHERE product_id = :id AND expires_at <= :now")
                .param("id", productId).param("now", now).update();
            boolean byLot = lots.tracks(productId);
            var chosen = byLot ? shortLots(reservation, productId, warehouseId, now) : List.<StockShortage>of();
            shortages.addAll(chosen);
            BigDecimal available = available(productId, warehouseId, stock, now);
            if (chosen.isEmpty() && (byLot || !allowNegative) && reservation.quantities().get(productId).compareTo(available) > 0) {
                shortages.add(new StockShortage(productId, null, available, false));
            }
        });
        if (shortages.isEmpty()) {
            stocks.keySet().forEach(productId -> setAside(reservation, productId, warehouseId, now));
        }
        return shortages;
    }

    /** Of the lots the invoice chose, those that expired or do not have as much. */
    private List<StockShortage> shortLots(StockReservation reservation, UUID productId, UUID warehouseId, OffsetDateTime now) {
        var shortages = new ArrayList<StockShortage>();
        for (var chosen : reservation.lotsOf(productId)) {
            var stock = lot(productId, warehouseId, chosen.lot(), now);
            boolean expired = stock.expired(BusinessDay.of(now.toInstant()));
            if (expired || chosen.quantity().compareTo(stock.free()) > 0) {
                shortages.add(new StockShortage(productId, chosen.lot(), expired ? BigDecimal.ZERO : stock.free(), expired));
            }
        }
        return shortages;
    }

    /** A lot in a warehouse, without units if it is not there. */
    LotStock lot(UUID productId, UUID warehouseId, String lot, OffsetDateTime now) {
        return lots.in(productId, warehouseId, now).stream().filter(s -> s.lot().equals(lot)).findFirst()
            .orElseGet(() -> new LotStock(lot, null, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    private void setAside(StockReservation reservation, UUID productId, UUID warehouseId, OffsetDateTime now) {
        BigDecimal quantity = reservation.quantities().get(productId);
        var chosen = lots.tracks(productId)
            ? LotAllocation.sellable(quantity, reservation.lotsOf(productId), lots.in(productId, warehouseId, now),
                BusinessDay.of(now.toInstant())) : List.<LotQuantity>of();
        jdbc.sql("""
                INSERT INTO stock_reservations (reservation_id, company_id, product_id, warehouse_id, quantity,
                                                expires_at)
                VALUES (:id, :companyId, :productId, :warehouseId, :quantity, :expiresAt)
                """)
            .param("id", reservation.id())
            .param("companyId", reservation.companyId())
            .param("productId", productId)
            .param("warehouseId", warehouseId)
            .param("quantity", quantity)
            .param("expiresAt", now.plus(ttl))
            .update();
        lots.reserve(reservation.id(), productId, chosen);
    }

    /**
     * What can leave a warehouse with {@code onHand} units: neither expired nor set aside by the invoices in progress. With the
     * product locked, nobody sets more aside.
     */
    BigDecimal available(UUID productId, UUID warehouseId, BigDecimal onHand, OffsetDateTime now) {
        if (lots.tracks(productId)) {
            return LotAllocation.available(lots.in(productId, warehouseId, now), BusinessDay.of(now.toInstant()));
        }
        return onHand.subtract(reserved(productId, warehouseId, now)).max(BigDecimal.ZERO);
    }

    private BigDecimal reserved(UUID productId, UUID warehouseId, OffsetDateTime now) {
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
