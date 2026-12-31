package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.PostedMovement;
import com.sanigest.catalog.inventory.dtos.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.dtos.StockTransfer;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.messaging.StockValueOutbox;
import com.sanigest.catalog.inventory.policy.StockAdjustmentPolicy;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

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
import java.util.stream.IntStream;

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
 *   <li>What appears or disappears is worth the average cost.</li>
 *   <li>It raises {@code version}: a simultaneous edit of the record fails instead of overwriting the stock.</li>
 * </ul>
 */
@Service
public class StockAdjustmentService {

    static final String NOT_TRACKED = "stockNotTracked";
    static final String PENDING_SALE = "stockPendingSale";

    private final JdbcClient jdbc;
    private final ProductRepository products;
    private final StockLedger ledger;
    private final StockLevels levels;
    private final WarehouseService warehouses;
    private final StockValueOutbox valued;

    public StockAdjustmentService(JdbcClient jdbc, ProductRepository products, StockLedger ledger, StockLevels levels,
            WarehouseService warehouses, StockValueOutbox valued) {
        this.jdbc = jdbc;
        this.products = products;
        this.ledger = ledger;
        this.levels = levels;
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
     * @return the id of the adjustment
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID lose(long companyId, UUID warehouseId, List<StockTransfer.Line> missing, String reason, UUID actorId, Instant now) {
        var lines = missing.stream().map(line -> {
            BigDecimal onHand = levels.lock(companyId, line.productId(), warehouseId).orElseThrow();
            return new AdjustStockCommand.Line(line.productId(), onHand, onHand.subtract(line.pending()));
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
            .param("notes", command.notes(), java.sql.Types.VARCHAR)
            .param("key", command.idempotencyKey()).param("actor", actorId).param("now", utc(now))
            .update();
        var posted = new ArrayList<PostedMovement>();
        for (var line : command.lines()) {
            jdbc.sql("""
                    INSERT INTO stock_adjustment_lines (adjustment_id, product_id, expected_stock, counted_stock)
                    VALUES (:id, :productId, :expected, :counted)
                    """)
                .param("id", id).param("productId", line.productId())
                .param("expected", line.expected()).param("counted", line.counted())
                .update();
            BigDecimal difference = line.counted().subtract(line.expected());
            if (difference.signum() == 0) continue;
            posted.add(ledger.post(new StockEntry(companyId, line.productId(), warehouseId, StockMovementKind.ADJUSTMENT, difference, null,
                null, new StockEntry.Document(id, number, null, null), StockLedger.dateOf(now), now), line.expected(), utc(now)));
        }
        valued.recorded(posted);
        return new StockAdjustment(id, number, command.lines().size(), posted.size(), now);
    }

    /** Locks the products and checks that what was counted is still comparable. It reports all the lines at once. */
    private void checkStock(AdjustStockCommand command, UUID warehouseId, Instant now) {
        var errors = new ValidationErrors();
        var lines = command.lines();
        IntStream.range(0, lines.size()).boxed().sorted(Comparator.comparing(i -> lines.get(i).productId())).forEach(i -> {
            var line = lines.get(i);
            var stock = levels.lock(command.companyId(), line.productId(), warehouseId);
            if (stock.isEmpty()) {
                errors.reject(StockAdjustmentPolicy.field(i), NOT_TRACKED);
            } else if (stock.get().compareTo(line.expected()) != 0) {
                errors.reject(StockAdjustmentPolicy.field(i), "stockChanged(stock=" + stock.get().stripTrailingZeros().toPlainString() + ")");
            } else if (hasPendingSale(line.productId(), warehouseId, now)) {
                errors.reject(StockAdjustmentPolicy.field(i), PENDING_SALE);
            }
        });
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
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
                SELECT a.id, a.number, a.created_at, count(*) AS counted,
                       count(*) FILTER (WHERE l.counted_stock <> l.expected_stock) AS changed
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
