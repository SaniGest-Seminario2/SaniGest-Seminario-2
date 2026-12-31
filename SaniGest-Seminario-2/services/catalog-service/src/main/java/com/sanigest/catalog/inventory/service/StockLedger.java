package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.PostedMovement;
import com.sanigest.catalog.inventory.dtos.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.policy.InventoryValue;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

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
    public PostedMovement post(StockEntry entry, BigDecimal onHand, OffsetDateTime now) {
        InventoryValue before = levels.value(entry.productId());
        BigDecimal units = entry.quantity();
        var change = units.signum() <= 0 ? before.out(units.negate())
            : before.in(units, entry.cost() == null ? before.costOf(units) : entry.cost());
        levels.set(entry.companyId(), entry.productId(), entry.warehouseId(), onHand.add(units), change.after(), now);
        return history.append(entry, change);
    }

    /**
     * Units that leave a warehouse for another one, or that arrive. The company's total and its value do not change. With the
     * product locked, as in {@link #post}.
     */
    public PostedMovement transfer(StockEntry entry, BigDecimal onHand, OffsetDateTime now) {
        levels.move(entry.companyId(), entry.productId(), entry.warehouseId(), onHand, entry.quantity(), now);
        return history.append(entry, levels.value(entry.productId()).unchanged());
    }

    /**
     * Leaves every unit of the product worth {@code unitCost}, with a movement without units in each warehouse that has some.
     * With the product locked and with units.
     *
     * @param defaultWarehouseId that of the movement if all the units are in transit
     */
    public List<PostedMovement> revalue(RevalueStockCommand command, StockEntry.Document document, UUID defaultWarehouseId,
            Instant occurredAt, OffsetDateTime now) {
        var units = levels.units(command.productId());
        if (units.isEmpty()) units.put(defaultWarehouseId, BigDecimal.ZERO);
        var changes = levels.value(command.productId()).revalued(command.unitCost(), List.copyOf(units.values())).iterator();
        var posted = new ArrayList<PostedMovement>();
        for (UUID warehouseId : units.keySet()) {
            posted.add(history.append(new StockEntry(command.companyId(), command.productId(), warehouseId,
                StockMovementKind.REVALUATION, BigDecimal.ZERO, null, null, document, dateOf(occurredAt), occurredAt), changes.next()));
        }
        levels.revalue(command.companyId(), command.productId(), posted.getLast().change().after(), now);
        return posted;
    }

    static LocalDate dateOf(Instant instant) {
        return LocalDate.ofInstant(instant, ZONE);
    }
}
