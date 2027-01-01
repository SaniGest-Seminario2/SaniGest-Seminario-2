package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.PostedMovement;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.exceptions.StockAdjustmentErrors;
import com.sanigest.catalog.inventory.messaging.outbox.StockAuditOutbox;
import com.sanigest.catalog.inventory.messaging.outbox.StockValueOutbox;
import com.sanigest.catalog.inventory.policy.StockAdjustmentPolicy;
import com.sanigest.catalog.inventory.repository.StockAdjustmentRepository;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockLotRepository;
import com.sanigest.catalog.inventory.repository.StockReservationRepository;
import com.sanigest.catalog.inventory.repository.StockSerialRepository;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrects stock with what was counted ({@code stock_adjustments}). All or nothing.
 * <ul>
 *   <li>It locks the products in id order, same as {@link StockMovementService} and {@link StockReservationService}.</li>
 *   <li>It counts one warehouse. If its stock is no longer what whoever counted saw, it rejects the line: writing
 *       what was counted would erase the sale or the purchase that happened in the meantime.</li>
 *   <li>It also rejects it if there is an invoice whose movement has not arrived yet: those units are already gone, but
 *       the stock still counts them, and they would be deducted twice.</li>
 *   <li>A product controlled by lot is counted lot by lot: each line is compared with the stock of its lot. A lot that was not
 *       there can be counted, and it enters with its expiry date.</li>
 *   <li>One controlled by serial number, serial by serial: each one is there or not. One that is in stock somewhere else cannot
 *       appear.</li>
 *   <li>What appears or disappears is worth the average cost.</li>
 *   <li>It raises {@code version}: a simultaneous edit of the record fails instead of overwriting the stock.</li>
 * </ul>
 */
@Service
public class StockAdjustmentService {

    private final StockAdjustmentRepository adjustments;
    private final StockReservationRepository reservations;
    private final ProductRepository products;
    private final StockLedger ledger;
    private final StockLevelRepository levels;
    private final StockLotRepository lots;
    private final StockSerialRepository serials;
    private final WarehouseService warehouses;
    private final StockValueOutbox valued;
    private final StockAuditOutbox auditOutbox;

    public StockAdjustmentService(StockAdjustmentRepository adjustments, StockReservationRepository reservations,
        ProductRepository products,
            StockLedger ledger, StockLevelRepository levels, StockLotRepository lots, StockSerialRepository serials,
            WarehouseService warehouses, StockValueOutbox valued, StockAuditOutbox auditOutbox) {
        this.adjustments = adjustments;
        this.reservations = reservations;
        this.products = products;
        this.ledger = ledger;
        this.levels = levels;
        this.lots = lots;
        this.serials = serials;
        this.warehouses = warehouses;
        this.valued = valued;
        this.auditOutbox = auditOutbox;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code lines[i].countedStock: mensaje; ...} */
    @Transactional
    public StockAdjustment adjust(AdjustStockCommand command, UUID actorId) {
        long companyId = command.companyId();
        // A company's adjustments go one at a time: two submissions with the same key do not cross.
        products.lock("stock-adjustment-" + companyId);
        var existing = adjustments.find(companyId, command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID warehouseId = warehouses.resolve(companyId, command.warehouseId());
        checkStock(command, warehouseId, now);

        return record(command, warehouseId, actorId, now);
    }

    /**
     * Takes out of a warehouse what was lost on the way to another one, already back in it.
     *
     * @param returned the movements that brought it back
     * @return the id of the adjustment
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID writeOff(long companyId, UUID warehouseId, List<PostedMovement> returned, String reason, UUID actorId,
        Instant now) {
        var lines = returned.stream().map(PostedMovement::entry).flatMap(entry -> {
            UUID productId = entry.productId();
            if (entry.lots().isEmpty()) {
                BigDecimal onHand = levels.lock(companyId, productId, warehouseId).orElseThrow();
                return Stream.of(new AdjustStockCommand.Line(productId, onHand, onHand.subtract(entry.quantity())));
            }
            return entry.lots().stream().map(lot -> {
                BigDecimal onHand = lots.onHand(productId, warehouseId, lot.lot());
                return new AdjustStockCommand.Line(productId, lot.lot(), null, onHand, onHand.subtract(lot.quantity()));
            });
        }).toList();
        return record(new AdjustStockCommand(companyId, warehouseId, UUID.randomUUID(), StockAdjustmentReason.LOSS, reason, lines),
            warehouseId, actorId, now).id();
    }

    /** With the products locked. */
    private StockAdjustment record(AdjustStockCommand command, UUID warehouseId, UUID actorId, Instant now) {
        long companyId = command.companyId();
        UUID id = UUID.randomUUID();
        String number = adjustments.nextNumber(companyId);
        adjustments.insert(id, number, warehouseId, command, actorId, toUtc(now));
        var posted = new ArrayList<PostedMovement>();
        for (var line : command.lines()) {
            adjustments.addLine(id, line);
            if (!line.lot().equals(LotQuantity.NONE)) lots.saveLot(line.productId(), line.lot(), line.expiresOn());
            BigDecimal difference = line.counted().subtract(line.expected());
            if (difference.signum() == 0) continue;
            // Of the warehouse: by lot, the previous line may have changed it.
            BigDecimal onHand = levels.lock(companyId, line.productId(), warehouseId).orElseThrow();
            posted.add(ledger.post(new StockEntry(companyId, line.productId(), warehouseId, StockMovementKind.ADJUSTMENT, difference, null,
                null, new StockEntry.Document(id, number, null, null), BusinessDay.of(now), now)
                .withLots(List.of(new LotQuantity(line.lot(), difference.abs()))), onHand, toUtc(now)));
        }
        valued.appendValuation(posted);
        var adjustment = new StockAdjustment(id, number, (int) command.lines().stream().map(AdjustStockCommand.Line::productId).distinct().count(),
            (int) posted.stream().map(movement -> movement.entry().productId()).distinct().count(), now);
        auditOutbox.appendCreated(adjustment, command, warehouseId, productNames(command), actorId);
        return adjustment;
    }

    private Map<UUID, String> productNames(AdjustStockCommand command) {
        var ids = command.lines().stream().map(AdjustStockCommand.Line::productId).distinct().toList();
        return products.findAllById(ids).stream().collect(Collectors.toMap(Product::getId, Product::getName));
    }

    /** Locks the products and checks that what was counted is still comparable. It reports all the lines at once. */
    private void checkStock(AdjustStockCommand command, UUID warehouseId, Instant now) {
        var errors = new ValidationErrors();
        var lines = command.lines();
        IntStream.range(0, lines.size()).boxed().sorted(Comparator.comparing(index -> lines.get(index).productId()))
            .forEach(index -> {
            var line = lines.get(index);
            var total = levels.lock(command.companyId(), line.productId(), warehouseId);
            if (total.isEmpty()) {
                errors.reject(StockAdjustmentPolicy.lineField(index), StockAdjustmentErrors.NOT_TRACKED);
                return;
            }
            boolean byLot = lots.tracksLots(line.productId());
            String wrongLot = byLot ? lotError(command.reason(), line, BusinessDay.of(now))
                : line.lot().equals(LotQuantity.NONE) ? null : StockAdjustmentErrors.LOT_NOT_TRACKED;
            BigDecimal stock = byLot ? lots.onHand(line.productId(), warehouseId, line.lot()) : total.get();
            if (wrongLot != null) {
                errors.reject("lines[" + index + "].lot", wrongLot);
            } else if (stock.compareTo(line.expected()) != 0) {
                errors.reject(StockAdjustmentPolicy.lineField(index),
                    "stockChanged(stock=" + stock.stripTrailingZeros().toPlainString() + ")");
            } else if (reservations.anyActive(line.productId(), warehouseId, toUtc(now))) {
                errors.reject(StockAdjustmentPolicy.lineField(index), StockAdjustmentErrors.PENDING_SALE);
            } else if (serials.tracksSerials(line.productId())) {
                checkSerial(line, index, errors);
            }
        });
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Units enter only in a lot; those that already are without one can leave, or be moved to one. */
    private String lotError(StockAdjustmentReason reason, AdjustStockCommand.Line line, LocalDate today) {
        if (line.lot().equals(LotQuantity.NONE) && line.counted().compareTo(line.expected()) > 0) {
            return serials.tracksSerials(line.productId()) ? StockAdjustmentErrors.SERIAL_REQUIRED
                : StockAdjustmentErrors.LOT_REQUIRED;
        }
        if (reason != StockAdjustmentReason.EXPIRED) return null;
        LocalDate expiresOn = line.expiresOn() == null ? lots.expiryOf(line.productId(), line.lot()) : line.expiresOn();
        return expiresOn != null && expiresOn.isBefore(today) ? null : StockAdjustmentErrors.LOT_NOT_EXPIRED;
    }

    /** With the stock of the line already checked: if it is 0, the serial is not in this warehouse. */
    private void checkSerial(AdjustStockCommand.Line line, int index, ValidationErrors errors) {
        boolean known = !line.lot().equals(LotQuantity.NONE);
        if (line.expiresOn() != null) {
            errors.reject("lines[" + index + "].expiresOn", "fieldNotAllowed");
        } else if (known && !SerialNumbers.isValid(line.lot())) {
            errors.reject("lines[" + index + "].lot", "invalidSerial");
        } else if (known && line.counted().compareTo(BigDecimal.ONE) > 0 || line.counted().stripTrailingZeros().scale() > 0) {
            errors.reject(StockAdjustmentPolicy.lineField(index), StockAdjustmentErrors.SERIAL_ONE_UNIT);
        } else if (known && line.counted().compareTo(line.expected()) > 0 && serials.inStock(line.productId(), line.lot())) {
            errors.reject("lines[" + index + "].lot", StockAdjustmentErrors.SERIAL_IN_STOCK);
        }
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
