package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.PostedMovement;
import com.sanigest.catalog.inventory.dtos.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.dtos.StockTransfer;
import com.sanigest.catalog.inventory.dtos.StockTransferAction;
import com.sanigest.catalog.inventory.dtos.StockTransferQuery;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.enums.StockTransferStatus;
import com.sanigest.catalog.inventory.policy.BusinessDay;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.StockLots;
import com.sanigest.catalog.inventory.repository.StockTransfers;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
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

    public static final String NOT_FOUND = "The transfer does not exist in the company";
    static final String VERSION_CONFLICT = "The transfer was changed by another user";
    static final String NOT_DRAFT = "status: transferNotDraft";
    static final String NOT_IN_TRANSIT = "status: transferNotInTransit";
    static final String SAME_WAREHOUSE = "transferSameWarehouse";
    static final String INACTIVE = "warehouseInactive";
    static final String LOT_EXPIRED = "lotExpired";
    static final String NOT_IN_TRANSFER = "transferWithoutProduct";

    private final StockTransfers transfers;
    private final ProductRepository products;
    private final Warehouses warehouses;
    private final StockLevels levels;
    private final StockLedger ledger;
    private final StockLots lots;
    private final StockReservationService reservations;
    private final StockAdjustmentService adjustments;

    public StockTransferService(StockTransfers transfers, ProductRepository products, Warehouses warehouses, StockLevels levels,
            StockLedger ledger, StockLots lots, StockReservationService reservations, StockAdjustmentService adjustments) {
        this.transfers = transfers;
        this.products = products;
        this.warehouses = warehouses;
        this.levels = levels;
        this.ledger = ledger;
        this.lots = lots;
        this.reservations = reservations;
        this.adjustments = adjustments;
    }

    @Transactional(readOnly = true)
    public PageResult<StockTransfer> page(StockTransferQuery query) {
        return transfers.page(query);
    }

    @Transactional(readOnly = true)
    public StockTransfer get(long companyId, UUID id) {
        return transfers.find(companyId, id).orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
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
        var now = utc(now());
        transfers.insert(id, values, actorId, now);
        transfers.done(new StockTransferAction(companyId, id, idempotencyKey, 0), "CREATE", actorId, now);
        return get(companyId, id);
    }

    @Transactional
    public StockTransfer update(UUID id, SaveStockTransferCommand values, long expectedVersion) {
        lock(values.companyId());
        require(current(values.companyId(), id, expectedVersion), StockTransferStatus.DRAFT, NOT_DRAFT);
        check(values);
        transfers.update(id, values);
        return get(values.companyId(), id);
    }

    /**
     * Takes the goods out of the source. INVALID_ARGUMENT in {@code lines[i].quantity} if they are not there, are set aside
     * or expired; in {@code lines[i].lot} if it is the chosen lot that expired.
     */
    @Transactional
    public StockTransfer send(StockTransferAction action, UUID actorId) {
        return act(action, "SEND", actorId, StockTransferStatus.DRAFT, NOT_DRAFT, (transfer, now) -> {
            var errors = new ValidationErrors();
            checkWarehouses(transfer.companyId(), transfer.fromWarehouseId(), transfer.toWarehouseId(), errors);
            throwIfAny(errors);
            var lines = transfer.lines();
            var onHand = new BigDecimal[lines.size()];
            byProduct(lines, StockTransfer.Line::productId).forEach(i -> {
                var line = lines.get(i);
                var stock = levels.lock(transfer.companyId(), line.productId(), transfer.fromWarehouseId());
                if (stock.isEmpty()) {
                    errors.reject("lines[" + i + "].productId", StockAdjustmentService.NOT_TRACKED);
                    return;
                }
                onHand[i] = stock.get();
                if (!checkLot(line.productId(), line.lot(), i, errors)) return;
                BigDecimal available;
                if (line.lot() == null) {
                    available = reservations.available(line.productId(), transfer.fromWarehouseId(), stock.get(), utc(now));
                } else {
                    var chosen = reservations.lot(line.productId(), transfer.fromWarehouseId(), line.lot(), utc(now));
                    if (chosen.expired(BusinessDay.of(now))) {
                        errors.reject("lines[" + i + "].lot", LOT_EXPIRED);
                        return;
                    }
                    available = chosen.free();
                }
                if (line.quantity().compareTo(available) > 0) {
                    errors.reject("lines[" + i + "].quantity", "transferNotAvailable(available=" + plain(available) + ")");
                }
            });
            throwIfAny(errors);
            for (int i = 0; i < onHand.length; i++) {
                var line = lines.get(i);
                move(transfer, line.productId(), transfer.fromWarehouseId(), StockMovementKind.TRANSFER_OUT, line.quantity().negate(),
                    onHand[i], line.lot() == null ? List.of() : List.of(new LotQuantity(line.lot(), line.quantity())), now);
            }
            transfers.sent(transfer.id(), actorId, utc(now));
        });
    }

    /** Puts what arrived in the destination. It stays in transit until everything arrives or it is closed. */
    @Transactional
    public StockTransfer receive(StockTransferAction action, List<SaveStockTransferCommand.Line> arrived, UUID actorId) {
        return act(action, "RECEIVE", actorId, StockTransferStatus.IN_TRANSIT, NOT_IN_TRANSIT, (transfer, now) -> {
            var errors = new ValidationErrors();
            for (int i = 0; i < arrived.size(); i++) {
                UUID productId = arrived.get(i).productId();
                var line = transfer.lines().stream().filter(l -> l.productId().equals(productId)).findFirst();
                if (line.isEmpty()) {
                    errors.reject("lines[" + i + "].productId", NOT_IN_TRANSFER);
                } else if (arrived.get(i).quantity().compareTo(line.get().pending()) > 0) {
                    errors.reject("lines[" + i + "].quantity", "transferNotPending(pending=" + plain(line.get().pending()) + ")");
                }
            }
            throwIfAny(errors);
            byProduct(arrived, SaveStockTransferCommand.Line::productId).forEach(i -> {
                var line = arrived.get(i);
                enter(transfer, line.productId(), transfer.toWarehouseId(), line.quantity(), now);
                transfers.arrived(transfer.id(), line.productId(), line.quantity());
            });
            transfers.received(transfer.id(), utc(now));
        });
    }

    /** What has not arrived will not: it is lost, at the average cost, with an adjustment in the source. */
    @Transactional
    public StockTransfer close(StockTransferAction action, String reason, UUID actorId) {
        return act(action, "CLOSE", actorId, StockTransferStatus.IN_TRANSIT, NOT_IN_TRANSIT, (transfer, now) -> {
            var missing = transfer.lines().stream().filter(line -> line.pending().signum() > 0)
                .sorted(Comparator.comparing(StockTransfer.Line::productId)).toList();
            // They come back in the lots in which they left, and are lost from them.
            var returned = missing.stream()
                .map(line -> enter(transfer, line.productId(), transfer.fromWarehouseId(), line.pending(), now)).toList();
            UUID adjustmentId = adjustments.lose(transfer.companyId(), transfer.fromWarehouseId(), returned, reason, actorId, now);
            transfers.closed(transfer.id(), reason, adjustmentId, utc(now));
        });
    }

    /** Only before it is sent. */
    @Transactional
    public StockTransfer cancel(StockTransferAction action, UUID actorId) {
        return act(action, "CANCEL", actorId, StockTransferStatus.DRAFT, NOT_DRAFT,
            (transfer, now) -> transfers.cancelled(transfer.id()));
    }

    private interface Step {
        void run(StockTransfer transfer, Instant now);
    }

    private StockTransfer act(StockTransferAction action, String what, UUID actorId, StockTransferStatus required, String otherwise,
            Step step) {
        lock(action.companyId());
        var done = transfers.doneWith(action.companyId(), action.idempotencyKey());
        if (done.isPresent()) {
            return get(action.companyId(), done.get());
        }
        var transfer = current(action.companyId(), action.transferId(), action.version());
        require(transfer, required, otherwise);
        Instant now = now();
        step.run(transfer, now);
        transfers.done(action, what, actorId, utc(now));
        return get(action.companyId(), action.transferId());
    }

    /** A company's transfers go one at a time: two submissions with the same key, or of the same one, do not cross. */
    private void lock(long companyId) {
        products.lock("stock-transfer-" + companyId);
    }

    private StockTransfer current(long companyId, UUID id, long expectedVersion) {
        var transfer = get(companyId, id);
        if (transfer.version() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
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
            if (!levels.tracks(values.companyId(), line.productId())) {
                errors.reject("lines[" + i + "].productId", StockAdjustmentService.NOT_TRACKED);
            } else {
                checkLot(line.productId(), line.lot(), i, errors);
            }
        }
        throwIfAny(errors);
    }

    /** @return {@code false} if the line says a lot and the product does not have them */
    private boolean checkLot(UUID productId, String lot, int line, ValidationErrors errors) {
        if (lot == null || lots.tracks(productId)) return true;
        errors.reject("lines[" + line + "].lot", StockAdjustmentService.LOT_NOT_TRACKED);
        return false;
    }

    /** Until the transaction ends they cannot be deactivated. */
    private void checkWarehouses(long companyId, UUID from, UUID to, ValidationErrors errors) {
        if (from.equals(to)) errors.reject("toWarehouseId", SAME_WAREHOUSE);
        checkWarehouse(companyId, from, "fromWarehouseId", errors);
        checkWarehouse(companyId, to, "toWarehouseId", errors);
    }

    private void checkWarehouse(long companyId, UUID id, String field, ValidationErrors errors) {
        var warehouse = warehouses.use(companyId, id);
        if (warehouse.isEmpty()) errors.reject(field, WarehouseService.NOT_FOUND);
        else if (!warehouse.get().active()) errors.reject(field, INACTIVE);
    }

    private PostedMovement enter(StockTransfer transfer, UUID productId, UUID warehouseId, BigDecimal units, Instant now) {
        // While something of a product is in transit, its tracking cannot be turned off.
        BigDecimal onHand = levels.lock(transfer.companyId(), productId, warehouseId).orElseThrow();
        return move(transfer, productId, warehouseId, StockMovementKind.TRANSFER_IN, units, onHand, List.of(), now);
    }

    private PostedMovement move(StockTransfer transfer, UUID productId, UUID warehouseId, StockMovementKind kind, BigDecimal units,
            BigDecimal onHand, List<LotQuantity> chosen, Instant now) {
        return ledger.transfer(new StockEntry(transfer.companyId(), productId, warehouseId, kind, units, null, null,
            new StockEntry.Document(transfer.id(), transfer.number(), null, null), BusinessDay.of(now), now).withLots(chosen),
            onHand, utc(now));
    }

    /** Positions of the lines, in the order in which products are locked. */
    private static <T> List<Integer> byProduct(List<T> lines, Function<T, UUID> productId) {
        return IntStream.range(0, lines.size()).boxed().sorted(Comparator.comparing(i -> productId.apply(lines.get(i)))).toList();
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    private static String plain(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
