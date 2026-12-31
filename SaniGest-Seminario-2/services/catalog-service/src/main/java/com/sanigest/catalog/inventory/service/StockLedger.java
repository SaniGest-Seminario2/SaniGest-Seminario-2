package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.policy.InventoryValue;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way in which units move: it changes the warehouse, the total, its value and the history together, so that the
 * movements of a product always add up to its stock and its value.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class StockLedger {

    /** SaniGest is only for Dominican companies for now: the same zone as the documents. */
    private static final ZoneId ZONE = ZoneId.of("America/Santo_Domingo");

    private final StockLevels levels;
    private final StockHistory history;

    public StockLedger(StockLevels levels, StockHistory history) {
        this.levels = levels;
        this.history = history;
    }

    /**
     * Call it with the product locked ({@link StockLevels#lock}).
     *
     * @param onHand units there were in the warehouse
     */
    public void post(StockEntry entry, BigDecimal onHand, OffsetDateTime now) {
        InventoryValue before = levels.value(entry.productId());
        BigDecimal units = entry.quantity();
        var change = units.signum() <= 0 ? before.out(units.negate())
            : before.in(units, entry.cost() == null ? before.costOf(units) : entry.cost());
        levels.set(entry.companyId(), entry.productId(), entry.warehouseId(), onHand.add(units), change.after(), now);
        history.append(entry, change);
    }

    static LocalDate dateOf(Instant instant) {
        return LocalDate.ofInstant(instant, ZONE);
    }
}
