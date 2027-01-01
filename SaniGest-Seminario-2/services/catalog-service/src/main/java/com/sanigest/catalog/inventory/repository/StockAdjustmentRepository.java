package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stock counts and corrections ({@code stock_adjustments}), with their lines and their numbering. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockAdjustmentRepository {

    private final JdbcClient jdbc;

    public StockAdjustmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StockAdjustment> find(long companyId, UUID idempotencyKey) {
        return jdbc.sql("""
                SELECT a.id, a.number, a.created_at, count(DISTINCT l.product_id) AS counted,
                       count(DISTINCT l.product_id) FILTER (WHERE l.counted_stock <> l.expected_stock) AS changed
                FROM stock_adjustments a JOIN stock_adjustment_lines l ON l.adjustment_id = a.id
                WHERE a.company_id = :companyId AND a.idempotency_key = :key
                GROUP BY a.id
                """)
            .param("companyId", companyId).param("key", idempotencyKey)
            .query((resultSet, row) -> new StockAdjustment(resultSet.getObject("id", UUID.class),
                resultSet.getString("number"),
                resultSet.getInt("counted"), resultSet.getInt("changed"),
                resultSet.getObject("created_at", OffsetDateTime.class).toInstant()))
            .optional();
    }

    /** {@code AJU-000001}. If the transaction is rolled back, the number is not consumed. */
    public String nextNumber(long companyId) {
        long value = jdbc.sql("""
                INSERT INTO stock_adjustment_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = stock_adjustment_sequences.last_value + 1
                RETURNING last_value
                """)
            .param("companyId", companyId).query(Long.class).single();
        return "AJU-" + String.format("%06d", value);
    }

    /** Without its lines: {@link #addLine}. */
    public void insert(UUID id, String number, UUID warehouseId, AdjustStockCommand command, UUID actorId, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO stock_adjustments (id, company_id, warehouse_id, number, reason, notes, idempotency_key,
                                               created_by, created_at)
                VALUES (:id, :companyId, :warehouseId, :number, :reason, :notes, :key, :actor, :now)
                """)
            .param("id", id).param("companyId", command.companyId()).param("warehouseId", warehouseId)
            .param("number", number)
            .param("reason", command.reason().name())
            .param("notes", command.notes(), Types.VARCHAR)
            .param("key", command.idempotencyKey()).param("actor", actorId).param("now", now)
            .update();
    }

    public void addLine(UUID adjustmentId, AdjustStockCommand.Line line) {
        jdbc.sql("""
                INSERT INTO stock_adjustment_lines (adjustment_id, product_id, lot, expires_on, expected_stock, counted_stock)
                VALUES (:id, :productId, :lot, :expiresOn, :expected, :counted)
                """)
            .param("lot", line.lot()).param("expiresOn", line.expiresOn(), Types.DATE)
            .param("id", adjustmentId).param("productId", line.productId())
            .param("expected", line.expected()).param("counted", line.counted())
            .update();
    }
}
