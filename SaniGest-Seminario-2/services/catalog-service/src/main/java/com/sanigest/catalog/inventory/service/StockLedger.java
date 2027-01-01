package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.PostedMovement;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockLotRepository;
import com.sanigest.catalog.inventory.repository.StockMovementRepository;
import com.sanigest.catalog.inventory.repository.StockSerialRepository;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;
import com.sanigest.catalog.inventory.utils.calculator.LotAllocation;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only way in which units move: it changes the warehouse, its lots, the total, its value and the history together, so that
 * the movements of a product always add up to its stock and its value, and its lots to its stock.
 * <p>
 * The lots of a movement are those that its entry asks for. If it asks for none, what its document took comes back to the lots
 * it left, and what it brought goes back from them. The rest leaves by expiry date, and enters without a lot.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class StockLedger {

    private final StockLevelRepository levels;
    private final StockMovementRepository history;
    private final StockLotRepository lots;
    private final StockSerialRepository serials;

    public StockLedger(StockLevelRepository levels, StockMovementRepository history, StockLotRepository lots,
        StockSerialRepository serials) {
        this.levels = levels;
        this.history = history;
        this.lots = lots;
        this.serials = serials;
    }

    /**
     * Call it with the product locked ({@link StockLevelRepository#lock}).
     *
     * @param onHand units there were in the warehouse
     */
    public PostedMovement post(StockEntry entry, BigDecimal onHand, OffsetDateTime now) {
        InventoryValue before = levels.findInventoryValue(entry.productId());
        BigDecimal units = entry.quantity();
        var change = units.signum() <= 0 ? before.issue(units.negate())
            : before.receive(units, entry.cost() == null ? before.costOf(units) : entry.cost());
        levels.set(entry.companyId(), entry.productId(), entry.warehouseId(), onHand.add(units), change.after(), now);
        return byLot(history.append(entry, change), now);
    }

    /**
     * Units that leave a warehouse for another one, or that arrive. The company's total and its value do not change. With the
     * product locked, as in {@link #post}.
     */
    public PostedMovement transfer(StockEntry entry, BigDecimal onHand, OffsetDateTime now) {
        levels.move(entry.companyId(), entry.productId(), entry.warehouseId(), onHand, entry.quantity(), now);
        return byLot(history.append(entry, levels.findInventoryValue(entry.productId()).unchanged()), now);
    }

    /**
     * Leaves every unit of the product worth {@code unitCost}, with a movement without units in each warehouse that has some.
     * With the product locked and with units.
     *
     * @param defaultWarehouseId that of the movement if all the units are in transit
     */
    public List<PostedMovement> revalue(RevalueStockCommand command, StockEntry.Document document, UUID defaultWarehouseId,
            Instant occurredAt, OffsetDateTime now) {
        var units = levels.findUnitsByWarehouse(command.productId());
        if (units.isEmpty()) units.put(defaultWarehouseId, BigDecimal.ZERO);
        var changes = levels.findInventoryValue(command.productId())
            .revalued(command.unitCost(), List.copyOf(units.values())).iterator();
        var posted = new ArrayList<PostedMovement>();
        for (UUID warehouseId : units.keySet()) {
            posted.add(history.append(new StockEntry(command.companyId(), command.productId(), warehouseId,
                StockMovementKind.REVALUATION, BigDecimal.ZERO, null, null, document, BusinessDay.of(occurredAt), occurredAt), changes.next()));
        }
        levels.revalue(command.companyId(), command.productId(), posted.getLast().change().after(), now);
        return posted;
    }

    private PostedMovement byLot(PostedMovement posted, OffsetDateTime now) {
        var entry = posted.entry();
        int sign = entry.quantity().signum();
        if (sign == 0 || !lots.tracksLots(entry.productId())) {
            return posted;
        }
        var wanted = new ArrayList<>(entry.lots());
        if (entry.document().id() != null) {
            lots.findNetQuantities(entry.productId(), entry.document().id()).stream()
                .filter(lot -> lot.quantity().signum() == -sign)
                .forEach(lot -> wanted.add(new LotQuantity(lot.lot(),
                    lot.quantity().abs().subtract(quantityInLot(entry.lots(), lot.lot())))));
        }
        boolean serialized = serials.tracksSerials(entry.productId());
        if (serialized && sign > 0) wanted.replaceAll(lot -> oneUnit(entry, lot));
        var moved = sign > 0 ? LotAllocation.allocateIncoming(entry.quantity(), wanted)
            : LotAllocation.allocateOutgoing(entry.quantity().negate(), wanted,
                lots.findInWarehouse(entry.productId(), entry.warehouseId(), now),
                BusinessDay.of(now.toInstant()));
        lots.move(posted.id(), entry.productId(), entry.warehouseId(), moved, sign);
        var done = entry.withLots(moved);
        if (serialized) serials.recordMovement(done, now);
        return new PostedMovement(posted.id(), done, posted.change());
    }

    /**
     * A serial number is a lot of a single unit. The document already exists, so one that is already in stock is not rejected:
     * its unit enters without a serial. What arrives from another warehouse is in stock, and it is the same one.
     */
    private LotQuantity oneUnit(StockEntry entry, LotQuantity lot) {
        if (lot.lot().equals(LotQuantity.NONE)) return lot;
        boolean repeated = entry.kind() != StockMovementKind.TRANSFER_IN && serials.inStock(entry.productId(), lot.lot());
        return new LotQuantity(lot.lot(), repeated ? BigDecimal.ZERO : lot.quantity().min(BigDecimal.ONE));
    }

    private static BigDecimal quantityInLot(List<LotQuantity> lots, String lot) {
        return lots.stream().filter(lotQuantity -> lotQuantity.lot().equals(lot)).map(LotQuantity::quantity)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
