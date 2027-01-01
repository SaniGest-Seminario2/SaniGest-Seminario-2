package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockTransferQuery;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.PostedMovement;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.exceptions.StockAdjustmentErrors;
import com.sanigest.catalog.inventory.exceptions.StockTransferErrors;
import com.sanigest.catalog.inventory.exceptions.WarehouseErrors;
import com.sanigest.catalog.inventory.messaging.outbox.StockAuditOutbox;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockLotRepository;
import com.sanigest.catalog.inventory.repository.StockSerialRepository;
import com.sanigest.catalog.inventory.repository.StockTransferRepository;
import com.sanigest.catalog.inventory.repository.WarehouseRepository;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves goods from one warehouse to another.
 * <ul>
 *   <li>Sending takes them out of the source, and each reception puts what arrived in the destination. In between they
 *       belong to no warehouse and nobody can sell them, but they still count in the company's units and value.</li>
 *   <li>Its movements are worth nothing: the average cost is of the whole company. They are not published for the
 *       accounting.</li>
 *   <li>What is missing when it is closed goes back to the source and leaves it with an adjustment, which is published.</li>
 *   <li>It locks the products in id order, same as {@link StockMovementService} and {@link StockAdjustmentService}.</li>
 * </ul>
 */
@Service
public class StockTransferService {

    private final StockTransferRepository transfers;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final StockLevelRepository levels;
    private final StockLedger ledger;
    private final StockLotRepository lots;
    private final StockSerialRepository serials;
    private final StockReservationService reservations;
    private final StockAdjustmentService adjustments;
    private final StockAuditOutbox auditOutbox;

    public StockTransferService(StockTransferRepository transfers, ProductRepository products,
        WarehouseRepository warehouses, StockLevelRepository levels,
            StockLedger ledger, StockLotRepository lots, StockSerialRepository serials,
            StockReservationService reservations, StockAdjustmentService adjustments, StockAuditOutbox auditOutbox) {
        this.transfers = transfers;
        this.products = products;
        this.warehouses = warehouses;
        this.levels = levels;
        this.ledger = ledger;
        this.lots = lots;
        this.serials = serials;
        this.reservations = reservations;
        this.adjustments = adjustments;
        this.auditOutbox = auditOutbox;
    }

    @Transactional(readOnly = true)
    public PageResult<StockTransfer> listTransfers(StockTransferQuery query) {
        return transfers.findPage(query);
    }

    @Transactional(readOnly = true)
    public StockTransfer get(long companyId, UUID id) {
        return transfers.find(companyId, id).orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, StockTransferErrors.NOT_FOUND));
    }

    /** A draft: it does not touch the stock. */
    @Transactional
    public StockTransfer create(SaveStockTransferCommand values, UUID idempotencyKey, UUID actorId) {
        long companyId = values.companyId();
        lock(companyId);
        var existing = transfers.doneWith(companyId, idempotencyKey);
        if (existing.isPresent()) {
            return get(companyId, existing.get());
        }
        check(values);
        UUID id = UUID.randomUUID();
        var now = toUtc(now());
        transfers.insert(id, values, actorId, now);
        transfers.recordAction(new StockTransferAction(companyId, id, idempotencyKey, 0), "CREATE", actorId, now);
        var created = get(companyId, id);
        auditOutbox.appendCreated(created, actorId);
        return created;
    }

    @Transactional
    public StockTransfer update(UUID id, SaveStockTransferCommand values, long expectedVersion, UUID actorId) {
        lock(values.companyId());
        var before = requireCurrentVersion(values.companyId(), id, expectedVersion);
        require(before, StockTransferStatus.DRAFT, StockTransferErrors.NOT_DRAFT);
        check(values);
        transfers.update(id, values);
        var updated = get(values.companyId(), id);
        auditOutbox.appendUpdated(before, updated, actorId);
        return updated;
    }

    /**
     * Takes the goods out of the source. INVALID_ARGUMENT in {@code lines[i].quantity} if they are not there, are set aside
     * or expired; in {@code lines[i].lot} if it is the chosen lot that expired.
     */
    @Transactional
    public StockTransfer send(StockTransferAction action, UUID actorId) {
        return performAction(action, "SEND", actorId, StockTransferStatus.DRAFT, StockTransferErrors.NOT_DRAFT,
            (transfer, now) -> {
            var errors = new ValidationErrors();
            checkWarehouses(transfer.companyId(), transfer.fromWarehouseId(), transfer.toWarehouseId(), errors);
            throwIfAny(errors);
            var lines = transfer.lines();
            var onHand = new BigDecimal[lines.size()];
            byProduct(lines, StockTransfer.Line::productId).forEach(index -> {
                var line = lines.get(index);
                var stock = levels.lock(transfer.companyId(), line.productId(), transfer.fromWarehouseId());
                if (stock.isEmpty()) {
                    errors.reject("lines[" + index + "].productId", StockAdjustmentErrors.NOT_TRACKED);
                    return;
                }
                onHand[index] = stock.get();
                if (!checkLot(line.productId(), line.lot(), line.serials(), index, errors)) return;
                if (serials.tracksSerials(line.productId())) {
                    checkSerials(transfer, line, index, now, errors);
                    return;
                }
                BigDecimal available;
                if (line.lot() == null) {
                    available = reservations.availableQuantity(line.productId(), transfer.fromWarehouseId(),
                        stock.get(), toUtc(now));
                } else {
                    var chosen = reservations.findLotStock(line.productId(), transfer.fromWarehouseId(), line.lot(),
                        toUtc(now));
                    if (chosen.expired(BusinessDay.of(now))) {
                        errors.reject("lines[" + index + "].lot", StockTransferErrors.LOT_EXPIRED);
                        return;
                    }
                    available = chosen.free();
                }
                if (line.quantity().compareTo(available) > 0) {
                    errors.reject("lines[" + index + "].quantity",
                        "transferNotAvailable(available=" + toPlainText(available) + ")");
                }
            });
            throwIfAny(errors);
            for (int i = 0; i < onHand.length; i++) {
                var line = lines.get(i);
                move(transfer, line.productId(), transfer.fromWarehouseId(), StockMovementKind.TRANSFER_OUT, line.quantity().negate(),
                    onHand[i], line.lot() == null ? toUnitLots(line.serials())
                    : List.of(new LotQuantity(line.lot(), line.quantity())), now);
            }
            transfers.markSent(transfer.id(), actorId, toUtc(now));
        });
    }

    /** Puts what arrived in the destination. It stays in transit until everything arrives or it is closed. */
    @Transactional
    public StockTransfer receive(StockTransferAction action, List<SaveStockTransferCommand.Line> arrived, UUID actorId) {
        return performAction(action, "RECEIVE", actorId, StockTransferStatus.IN_TRANSIT,
            StockTransferErrors.NOT_IN_TRANSIT, (transfer, now) -> {
            var errors = new ValidationErrors();
            var came = new ArrayList<List<String>>();
            for (int i = 0; i < arrived.size(); i++) {
                came.add(arrived.get(i).serials());
                UUID productId = arrived.get(i).productId();
                var line = transfer.lines().stream().filter(candidate -> candidate.productId().equals(productId))
                    .findFirst();
                if (line.isEmpty()) {
                    errors.reject("lines[" + i + "].productId", StockTransferErrors.NOT_IN_TRANSFER);
                } else if (arrived.get(i).quantity().compareTo(line.get().pending()) > 0) {
                    errors.reject("lines[" + i + "].quantity",
                        "transferNotPending(pending=" + toPlainText(line.get().pending()) + ")");
                } else {
                    came.set(i, arrivedSerials(line.get(), arrived.get(i), i, errors));
                }
            }
            throwIfAny(errors);
            byProduct(arrived, SaveStockTransferCommand.Line::productId).forEach(index -> {
                var line = arrived.get(index);
                enter(transfer, line.productId(), transfer.toWarehouseId(), line.quantity(),
                    toUnitLots(came.get(index)), now);
                transfers.addReceived(transfer.id(), line.productId(), line.quantity(), came.get(index));
            });
            transfers.markReceived(transfer.id(), toUtc(now));
        });
    }

    /** What has not arrived will not: it is lost, at the average cost, with an adjustment in the source. */
    @Transactional
    public StockTransfer close(StockTransferAction action, String reason, UUID actorId) {
        return performAction(action, "CLOSE", actorId, StockTransferStatus.IN_TRANSIT,
            StockTransferErrors.NOT_IN_TRANSIT, (transfer, now) -> {
            var missing = transfer.lines().stream().filter(line -> line.pending().signum() > 0)
                .sorted(Comparator.comparing(StockTransfer.Line::productId)).toList();
            // They come back in the lots in which they left, and are lost from them.
            var returned = missing.stream()
                .map(line -> enter(transfer, line.productId(), transfer.fromWarehouseId(), line.pending(),
                    toUnitLots(line.pendingSerials()), now))
                .toList();
            UUID adjustmentId = adjustments.writeOff(transfer.companyId(), transfer.fromWarehouseId(), returned, reason,
                actorId, now);
            transfers.markClosed(transfer.id(), reason, adjustmentId, toUtc(now));
        });
    }

    /** Only before it is sent. */
    @Transactional
    public StockTransfer cancel(StockTransferAction action, UUID actorId) {
        return performAction(action, "CANCEL", actorId, StockTransferStatus.DRAFT, StockTransferErrors.NOT_DRAFT,
            (transfer, now) -> transfers.markCancelled(transfer.id()));
    }

    private interface Step {
        void run(StockTransfer transfer, Instant now);
    }

    private StockTransfer performAction(StockTransferAction action, String what, UUID actorId,
        StockTransferStatus required, String otherwise,
            Step step) {
        lock(action.companyId());
        var done = transfers.doneWith(action.companyId(), action.idempotencyKey());
        if (done.isPresent()) {
            return get(action.companyId(), done.get());
        }
        var transfer = requireCurrentVersion(action.companyId(), action.transferId(), action.version());
        require(transfer, required, otherwise);
        Instant now = now();
        step.run(transfer, now);
        transfers.recordAction(action, what, actorId, toUtc(now));
        var after = get(action.companyId(), action.transferId());
        auditOutbox.appendUpdated(transfer, after, actorId);
        return after;
    }

    /** A company's transfers go one at a time: two submissions with the same key, or of the same one, do not cross. */
    private void lock(long companyId) {
        products.lock("stock-transfer-" + companyId);
    }

    private StockTransfer requireCurrentVersion(long companyId, UUID id, long expectedVersion) {
        var transfer = get(companyId, id);
        if (transfer.version() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, StockTransferErrors.VERSION_CONFLICT);
        }
        return transfer;
    }

    private static void require(StockTransfer transfer, StockTransferStatus status, String otherwise) {
        if (transfer.status() != status) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, otherwise);
        }
    }

    private void check(SaveStockTransferCommand values) {
        var errors = new ValidationErrors();
        checkWarehouses(values.companyId(), values.fromWarehouseId(), values.toWarehouseId(), errors);
        for (int i = 0; i < values.lines().size(); i++) {
            var line = values.lines().get(i);
            if (!levels.tracksInventory(values.companyId(), line.productId())) {
                errors.reject("lines[" + i + "].productId", StockAdjustmentErrors.NOT_TRACKED);
            } else {
                checkLot(line.productId(), line.lot(), line.serials(), i, errors);
            }
        }
        throwIfAny(errors);
    }

    /** @return {@code false} if the line says a lot or serial numbers and the product does not have them */
    private boolean checkLot(UUID productId, String lot, List<String> chosen, int line, ValidationErrors errors) {
        boolean serialized = serials.tracksSerials(productId);
        boolean wrongLot = lot != null && (serialized || !lots.tracksLots(productId));
        boolean wrongSerials = !chosen.isEmpty() && !serialized;
        if (wrongLot) errors.reject("lines[" + line + "].lot", StockAdjustmentErrors.LOT_NOT_TRACKED);
        if (wrongSerials) errors.reject("lines[" + line + "].serials", StockTransferErrors.SERIAL_NOT_TRACKED);
        return !wrongLot && !wrongSerials;
    }

    /** One for each unit, all of them in the source and not set aside. */
    private void checkSerials(StockTransfer transfer, StockTransfer.Line line, int index, Instant now,
        ValidationErrors errors) {
        SerialNumbers.requireOnePerUnit(line.quantity(), line.serials(), "lines[" + index + "].", errors);
        var stocked = serials.findStocked(transfer.companyId(), line.productId(), line.serials(), toUtc(now));
        for (String serial : line.serials()) {
            if (!stocked.getOrDefault(serial, Optional.empty()).equals(Optional.of(transfer.fromWarehouseId()))) {
                errors.reject("lines[" + index + "].serials", "serialNotAvailable(serial=" + serial + ")");
            }
        }
    }

    /** The serial numbers of what arrived. When all that was pending arrives, it is not necessary to say them. */
    private static List<String> arrivedSerials(StockTransfer.Line sent, SaveStockTransferCommand.Line arrived,
        int index, ValidationErrors errors) {
        if (sent.serials().isEmpty()) {
            if (!arrived.serials().isEmpty()) errors.reject("lines[" + index + "].serials",
                StockTransferErrors.SERIAL_NOT_TRACKED);
            return List.of();
        }
        var pending = sent.pendingSerials();
        if (arrived.serials().isEmpty() && arrived.quantity().compareTo(sent.pending()) == 0) return pending;
        SerialNumbers.requireOnePerUnit(arrived.quantity(), arrived.serials(), "lines[" + index + "].", errors);
        SerialNumbers.requireIn(pending, arrived.serials(), "lines[" + index + "].", errors);
        return arrived.serials();
    }

    /** Each serial number is a lot of a single unit. */
    private static List<LotQuantity> toUnitLots(List<String> serials) {
        return serials.stream().map(serial -> new LotQuantity(serial, BigDecimal.ONE)).toList();
    }

    /** Until the transaction ends they cannot be deactivated. */
    private void checkWarehouses(long companyId, UUID from, UUID to, ValidationErrors errors) {
        if (from.equals(to)) errors.reject("toWarehouseId", StockTransferErrors.SAME_WAREHOUSE);
        checkWarehouse(companyId, from, "fromWarehouseId", errors);
        checkWarehouse(companyId, to, "toWarehouseId", errors);
    }

    private void checkWarehouse(long companyId, UUID id, String field, ValidationErrors errors) {
        var warehouse = warehouses.findForShare(companyId, id);
        if (warehouse.isEmpty()) errors.reject(field, WarehouseErrors.NOT_FOUND);
        else if (!warehouse.get().active()) errors.reject(field, StockTransferErrors.INACTIVE);
    }

    private PostedMovement enter(StockTransfer transfer, UUID productId, UUID warehouseId, BigDecimal units, List<LotQuantity> chosen,
            Instant now) {
        // While something of a product is in transit, its tracking cannot be turned off.
        BigDecimal onHand = levels.lock(transfer.companyId(), productId, warehouseId).orElseThrow();
        return move(transfer, productId, warehouseId, StockMovementKind.TRANSFER_IN, units, onHand, chosen, now);
    }

    private PostedMovement move(StockTransfer transfer, UUID productId, UUID warehouseId, StockMovementKind kind, BigDecimal units,
            BigDecimal onHand, List<LotQuantity> chosen, Instant now) {
        return ledger.transfer(new StockEntry(transfer.companyId(), productId, warehouseId, kind, units, null, null,
            new StockEntry.Document(transfer.id(), transfer.number(), null, null), BusinessDay.of(now), now).withLots(chosen),
            onHand, toUtc(now));
    }

    /** Positions of the lines, in the order in which products are locked. */
    private static <T> List<Integer> byProduct(List<T> lines, Function<T, UUID> productId) {
        return IntStream.range(0, lines.size()).boxed()
            .sorted(Comparator.comparing(index -> productId.apply(lines.get(index)))).toList();
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    private static String toPlainText(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
