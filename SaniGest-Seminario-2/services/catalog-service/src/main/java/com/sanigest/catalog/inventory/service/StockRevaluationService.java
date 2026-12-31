package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.dtos.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.dtos.StockRevaluation;
import com.sanigest.catalog.inventory.messaging.StockValueOutbox;
import com.sanigest.catalog.inventory.policy.InventoryValue;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrects what each unit of a product's stock is worth. It is the only way to do it: editing the cost in the record does not
 * revalue what there is. It keeps who did it and why, and does not change the units.
 */
@Service
public class StockRevaluationService {

    static final String NO_STOCK = "unitCost: revaluationNoStock";
    static final String NO_CHANGE = "unitCost: revaluationNoChange";

    private final JdbcClient jdbc;
    private final ProductRepository products;
    private final StockLedger ledger;
    private final StockLevels levels;
    private final Warehouses warehouses;
    private final StockValueOutbox valued;

    public StockRevaluationService(JdbcClient jdbc, ProductRepository products, StockLedger ledger, StockLevels levels,
            Warehouses warehouses, StockValueOutbox valued) {
        this.jdbc = jdbc;
        this.products = products;
        this.ledger = ledger;
        this.levels = levels;
        this.warehouses = warehouses;
        this.valued = valued;
    }

    /** What was sold without having it (negative stock) is corrected by the purchase that covers it, not here. */
    @Transactional
    public StockRevaluation revalue(RevalueStockCommand command, UUID actorId) {
        long companyId = command.companyId();
        // A company's revaluations go one at a time: two submissions with the same key do not cross.
        products.lock("stock-revaluation-" + companyId);
        var existing = find(companyId, command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        UUID defaultWarehouseId = warehouses.defaultOf(companyId);
        if (levels.lock(companyId, command.productId(), defaultWarehouseId).isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "productId: " + StockAdjustmentService.NOT_TRACKED);
        }
        InventoryValue before = levels.value(command.productId());
        if (before.quantity().signum() <= 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NO_STOCK);
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        OffsetDateTime utc = now.atOffset(ZoneOffset.UTC);
        UUID id = UUID.randomUUID();
        String number = nextNumber(companyId);
        var posted = ledger.revalue(command, new StockEntry.Document(id, number, null, null), defaultWarehouseId, now, utc);
        InventoryValue after = posted.getLast().change().after();
        if (after.value().compareTo(before.value()) == 0) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NO_CHANGE);
        }
        valued.recorded(posted);
        jdbc.sql("""
                INSERT INTO stock_revaluations (id, company_id, product_id, number, reason, previous_unit_cost, unit_cost,
                                                previous_value, value, idempotency_key, created_by, created_at)
                VALUES (:id, :companyId, :productId, :number, :reason, :previousCost, :unitCost, :previousValue, :value, :key,
                        :actor, :now)
                """)
            .param("id", id).param("companyId", companyId).param("productId", command.productId())
            .param("number", number).param("reason", command.reason())
            .param("previousCost", before.average()).param("unitCost", after.average())
            .param("previousValue", before.value()).param("value", after.value())
            .param("key", command.idempotencyKey()).param("actor", actorId).param("now", utc)
            .update();
        return new StockRevaluation(id, number, command.productId(), before.average(), after.average(), before.value(),
            after.value(), now);
    }

    private Optional<StockRevaluation> find(long companyId, UUID idempotencyKey) {
        return jdbc.sql("SELECT * FROM stock_revaluations WHERE company_id = :companyId AND idempotency_key = :key")
            .param("companyId", companyId).param("key", idempotencyKey)
            .query((rs, row) -> new StockRevaluation(rs.getObject("id", UUID.class), rs.getString("number"),
                rs.getObject("product_id", UUID.class), rs.getBigDecimal("previous_unit_cost"), rs.getBigDecimal("unit_cost"),
                rs.getBigDecimal("previous_value"), rs.getBigDecimal("value"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()))
            .optional();
    }

    /** {@code REV-000001}. If the transaction is rolled back, the number is not consumed. */
    private String nextNumber(long companyId) {
        long value = jdbc.sql("""
                INSERT INTO stock_revaluation_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = stock_revaluation_sequences.last_value + 1
                RETURNING last_value
                """)
            .param("companyId", companyId).query(Long.class).single();
        return "REV-" + String.format("%06d", value);
    }
}
