package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.PostedMovement;
import com.sanigest.catalog.inventory.dtos.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.messaging.StockValueOutbox;
import com.sanigest.catalog.inventory.policy.BusinessDay;
import com.sanigest.catalog.inventory.policy.StockAdjustmentPolicy;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.StockLots;
import com.sanigest.catalog.inventory.repository.StockSerials;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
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

    static final String NOT_TRACKED = "stockNotTracked";
    static final String PENDING_SALE = "stockPendingSale";
    static final String LOT_REQUIRED = "lotRequired";
    static final String LOT_NOT_TRACKED = "lotNotTracked";
    static final String LOT_NOT_EXPIRED = "lotNotExpired";
    static final String SERIAL_REQUIRED = "serialRequired";
    static final String SERIAL_ONE_UNIT = "serialOneUnit";
    static final String SERIAL_IN_STOCK = "serialInStock";

    private final JdbcClient jdbc;
    private final ProductRepository products;
    private final StockLedger ledger;
    private final StockLevels levels;
    private final StockLots lots;
    private final StockSerials serials;
    private final WarehouseService warehouses;
    private final StockValueOutbox valued;

    public StockAdjustmentService(JdbcClient jdbc, ProductRepository products, StockLedger ledger, StockLevels levels,
            StockLots lots, StockSerials serials, WarehouseService warehouses, StockValueOutbox valued) {
        this.jdbc = jdbc;
        this.products = products;
        this.ledger = ledger;
        this.levels = levels;
        this.lots = lots;
        this.serials = serials;
        this.warehouses = warehouses;
        this.valued = valued;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code lines[i].countedStock: mensaje; ...} */
    @Transactional
    public StockAdjustment adjust(AdjustStockCommand command, UUID actorId) {
        long companyId = command.companyId();
        // A company's adjustments go one at a time: two submissions with the same key do not cross.
        products.lock("stock-adjustment-" + companyId);
        var existing = find(companyId, command.idempotencyKey());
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
    public UUID lose(long companyId, UUID warehouseId, List<PostedMovement> returned, String reason, UUID actorId, Instant now) {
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
        String number = nextNumber(companyId);
        jdbc.sql("""
                INSERT INTO stock_adjustments (id, company_id, warehouse_id, number, reason, notes, idempotency_key,
                                               created_by, created_at)
                VALUES (:id, :companyId, :warehouseId, :number, :reason, :notes, :key, :actor, :now)
                """)
            .param("id", id).param("companyId", companyId).param("warehouseId", warehouseId)
            .param("number", number)
            .param("reason", command.reason().name())
            .param("notes", command.notes(), Types.VARCHAR)
            .param("key", command.idempotencyKey()).param("actor", actorId).param("now", utc(now))
            .update();
        var posted = new ArrayList<PostedMovement>();
        for (var line : command.lines()) {
            jdbc.sql("""
                    INSERT INTO stock_adjustment_lines (adjustment_id, product_id, lot, expires_on, expected_stock, counted_stock)
                    VALUES (:id, :productId, :lot, :expiresOn, :expected, :counted)
                    """)
                .param("lot", line.lot()).param("expiresOn", line.expiresOn(), Types.DATE)
                .param("id", id).param("productId", line.productId())
                .param("expected", line.expected()).param("counted", line.counted())
                .update();
            if (!line.lot().equals(LotQuantity.NONE)) lots.define(line.productId(), line.lot(), line.expiresOn());
            BigDecimal difference = line.counted().subtract(line.expected());
            if (difference.signum() == 0) continue;
            // Of the warehouse: by lot, the previous line may have changed it.
            BigDecimal onHand = levels.lock(companyId, line.productId(), warehouseId).orElseThrow();
            posted.add(ledger.post(new StockEntry(companyId, line.productId(), warehouseId, StockMovementKind.ADJUSTMENT, difference, null,
                null, new StockEntry.Document(id, number, null, null), BusinessDay.of(now), now)
                .withLots(List.of(new LotQuantity(line.lot(), difference.abs()))), onHand, utc(now)));
        }
        valued.recorded(posted);
        return new StockAdjustment(id, number, (int) command.lines().stream().map(AdjustStockCommand.Line::productId).distinct().count(),
            (int) posted.stream().map(movement -> movement.entry().productId()).distinct().count(), now);
    }

    /** Locks the products and checks that what was counted is still comparable. It reports all the lines at once. */
    private void checkStock(AdjustStockCommand command, UUID warehouseId, Instant now) {
        var errors = new ValidationErrors();
        var lines = command.lines();
        IntStream.range(0, lines.size()).boxed().sorted(Comparator.comparing(i -> lines.get(i).productId())).forEach(i -> {
            var line = lines.get(i);
            var total = levels.lock(command.companyId(), line.productId(), warehouseId);
            if (total.isEmpty()) {
                errors.reject(StockAdjustmentPolicy.field(i), NOT_TRACKED);
                return;
            }
            boolean byLot = lots.tracks(line.productId());
            String wrongLot = byLot ? lotError(command.reason(), line, BusinessDay.of(now))
                : line.lot().equals(LotQuantity.NONE) ? null : LOT_NOT_TRACKED;
            BigDecimal stock = byLot ? lots.onHand(line.productId(), warehouseId, line.lot()) : total.get();
            if (wrongLot != null) {
                errors.reject("lines[" + i + "].lot", wrongLot);
            } else if (stock.compareTo(line.expected()) != 0) {
                errors.reject(StockAdjustmentPolicy.field(i), "stockChanged(stock=" + stock.stripTrailingZeros().toPlainString() + ")");
            } else if (hasPendingSale(line.productId(), warehouseId, now)) {
                errors.reject(StockAdjustmentPolicy.field(i), PENDING_SALE);
            } else if (serials.tracks(line.productId())) {
                checkSerial(line, i, errors);
            }
        });
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Units enter only in a lot; those that already are without one can leave, or be moved to one. */
    private String lotError(StockAdjustmentReason reason, AdjustStockCommand.Line line, LocalDate today) {
        if (line.lot().equals(LotQuantity.NONE) && line.counted().compareTo(line.expected()) > 0) {
            return serials.tracks(line.productId()) ? SERIAL_REQUIRED : LOT_REQUIRED;
        }
        if (reason != StockAdjustmentReason.EXPIRED) return null;
        LocalDate expiresOn = line.expiresOn() == null ? lots.expiryOf(line.productId(), line.lot()) : line.expiresOn();
        return expiresOn != null && expiresOn.isBefore(today) ? null : LOT_NOT_EXPIRED;
    }

    /** With the stock of the line already checked: if it is 0, the serial is not in this warehouse. */
    private void checkSerial(AdjustStockCommand.Line line, int i, ValidationErrors errors) {
        boolean known = !line.lot().equals(LotQuantity.NONE);
        if (line.expiresOn() != null) {
            errors.reject("lines[" + i + "].expiresOn", "fieldNotAllowed");
        } else if (known && !SerialNumbers.valid(line.lot())) {
            errors.reject("lines[" + i + "].lot", "invalidSerial");
        } else if (known && line.counted().compareTo(BigDecimal.ONE) > 0 || line.counted().stripTrailingZeros().scale() > 0) {
            errors.reject(StockAdjustmentPolicy.field(i), SERIAL_ONE_UNIT);
        } else if (known && line.counted().compareTo(line.expected()) > 0 && serials.inStock(line.productId(), line.lot())) {
            errors.reject("lines[" + i + "].lot", SERIAL_IN_STOCK);
        }
    }

    private boolean hasPendingSale(UUID productId, UUID warehouseId, Instant now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_reservations
                               WHERE product_id = :id AND warehouse_id = :warehouseId AND expires_at > :now)
                """)
            .param("id", productId).param("warehouseId", warehouseId).param("now", utc(now)).query(Boolean.class).single();
    }

    private Optional<StockAdjustment> find(long companyId, UUID idempotencyKey) {
        return jdbc.sql("""
                SELECT a.id, a.number, a.created_at, count(DISTINCT l.product_id) AS counted,
                       count(DISTINCT l.product_id) FILTER (WHERE l.counted_stock <> l.expected_stock) AS changed
                FROM stock_adjustments a JOIN stock_adjustment_lines l ON l.adjustment_id = a.id
                WHERE a.company_id = :companyId AND a.idempotency_key = :key
                GROUP BY a.id
                """)
            .param("companyId", companyId).param("key", idempotencyKey)
            .query((rs, row) -> new StockAdjustment(rs.getObject("id", UUID.class), rs.getString("number"),
                rs.getInt("counted"), rs.getInt("changed"), rs.getObject("created_at", OffsetDateTime.class).toInstant()))
            .optional();
    }

    /** {@code AJU-000001}. If the transaction is rolled back, the number is not consumed. */
    private String nextNumber(long companyId) {
        long value = jdbc.sql("""
                INSERT INTO stock_adjustment_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = stock_adjustment_sequences.last_value + 1
                RETURNING last_value
                """)
            .param("companyId", companyId).query(Long.class).single();
        return "AJU-" + String.format("%06d", value);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
