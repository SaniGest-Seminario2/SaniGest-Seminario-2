package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Corrections of what the stock is worth ({@code stock_revaluations}), with their numbering. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockRevaluationRepository {

    private final JdbcClient jdbc;

    public StockRevaluationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<StockRevaluation> find(long companyId, UUID idempotencyKey) {
        return jdbc.sql("SELECT * FROM stock_revaluations WHERE company_id = :companyId AND idempotency_key = :key")
            .param("companyId", companyId).param("key", idempotencyKey)
            .query((resultSet, row) -> new StockRevaluation(resultSet.getObject("id", UUID.class),
                resultSet.getString("number"),
                resultSet.getObject("product_id", UUID.class), resultSet.getBigDecimal("previous_unit_cost"),
                resultSet.getBigDecimal("unit_cost"),
                resultSet.getBigDecimal("previous_value"), resultSet.getBigDecimal("value"),
                resultSet.getObject("created_at", OffsetDateTime.class).toInstant()))
            .optional();
    }

    /** {@code REV-000001}. If the transaction is rolled back, the number is not consumed. */
    public String nextNumber(long companyId) {
        long value = jdbc.sql("""
                INSERT INTO stock_revaluation_sequences (company_id, last_value) VALUES (:companyId, 1)
                ON CONFLICT (company_id) DO UPDATE SET last_value = stock_revaluation_sequences.last_value + 1
                RETURNING last_value
                """)
            .param("companyId", companyId).query(Long.class).single();
        return "REV-" + String.format("%06d", value);
    }

    public void insert(StockRevaluation revaluation, RevalueStockCommand command, UUID actorId) {
        jdbc.sql("""
                INSERT INTO stock_revaluations (id, company_id, product_id, number, reason, previous_unit_cost, unit_cost,
                                                previous_value, value, idempotency_key, created_by, created_at)
                VALUES (:id, :companyId, :productId, :number, :reason, :previousCost, :unitCost, :previousValue, :value, :key,
                        :actor, :now)
                """)
            .param("id", revaluation.id()).param("companyId", command.companyId()).param("productId", command.productId())
            .param("number", revaluation.number()).param("reason", command.reason())
            .param("previousCost", revaluation.previousUnitCost()).param("unitCost", revaluation.unitCost())
            .param("previousValue", revaluation.previousValue()).param("value", revaluation.value())
            .param("key", command.idempotencyKey()).param("actor", actorId)
            .param("now", revaluation.createdAt().atOffset(ZoneOffset.UTC))
            .update();
    }
}
