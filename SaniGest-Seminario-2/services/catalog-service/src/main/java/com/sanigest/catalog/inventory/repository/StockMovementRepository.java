package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.view.PostedMovement;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.dtos.view.StockMovement;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stock history ({@code stock_movements}). Rows are only added: it is immutable. */
@Repository
public class StockMovementRepository {

    private final JdbcClient jdbc;

    public StockMovementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** It must run in the transaction that changes the stock: either both changes are saved or neither is. */
    @Transactional(propagation = Propagation.MANDATORY)
    public PostedMovement append(StockEntry entry, InventoryValue.Change change) {
        var document = entry.document();
        long id = jdbc.sql("""
                INSERT INTO stock_movements (company_id, product_id, warehouse_id, kind, quantity, missing, stock_after,
                                             unit_cost, value, cost_difference, value_after, average_after, document_id,
                                             document_number, part_id, part_number, document_date, occurred_at)
                VALUES (:companyId, :productId, :warehouseId, :kind, :quantity, :missing, :stockAfter, :unitCost, :value,
                        :difference, :valueAfter, :averageAfter, :documentId, :documentNumber, :partId, :partNumber,
                        :documentDate, :occurredAt)
                RETURNING id
                """)
            .param("companyId", entry.companyId())
            .param("productId", entry.productId())
            .param("warehouseId", entry.warehouseId())
            .param("kind", entry.kind().name())
            .param("quantity", entry.quantity())
            .param("missing", entry.missing(), Types.NUMERIC)
            .param("stockAfter", change.after().quantity())
            .param("unitCost", change.unitCost())
            .param("value", change.value())
            .param("difference", change.difference())
            .param("valueAfter", change.after().value())
            .param("averageAfter", change.after().average())
            .param("documentId", document.id(), Types.OTHER)
            .param("documentNumber", document.number(), Types.VARCHAR)
            .param("partId", document.partId(), Types.OTHER)
            .param("partNumber", document.partNumber(), Types.VARCHAR)
            .param("documentDate", entry.documentDate())
            .param("occurredAt", entry.occurredAt().atOffset(ZoneOffset.UTC))
            .query(Long.class).single();
        return new PostedMovement(id, entry, change);
    }

    /** What an invoice took out of a product; empty if it took nothing or it was before the stock had a value. */
    public Optional<InventoryValue.Sold> soldIn(long companyId, UUID productId, UUID invoiceId) {
        return jdbc.sql("""
                SELECT -sum(quantity) FILTER (WHERE kind = 'SALE') AS sold, -sum(value) FILTER (WHERE kind = 'SALE') AS cost,
                       coalesce(sum(quantity) FILTER (WHERE kind = 'CUSTOMER_RETURN'), 0) AS returned
                FROM stock_movements
                WHERE company_id = :companyId AND product_id = :productId AND document_id = :invoiceId
                    AND kind IN ('SALE', 'CUSTOMER_RETURN')
                HAVING sum(value) FILTER (WHERE kind = 'SALE') IS NOT NULL
                """)
            .param("companyId", companyId).param("productId", productId).param("invoiceId", invoiceId)
            .query((resultSet, row) -> new InventoryValue.Sold(resultSet.getBigDecimal("sold"),
                resultSet.getBigDecimal("cost"),
                resultSet.getBigDecimal("returned")))
            .optional();
    }

    /** Stock that the product was recorded with; 0 if it had none. */
    public BigDecimal openingStock(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT coalesce(sum(quantity), 0) FROM stock_movements
                WHERE company_id = :companyId AND product_id = :productId AND kind IN ('INITIAL', 'OPENING')
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(BigDecimal.class).single();
    }

    /** A movement, or a transfer that may not have moved anything yet. */
    public boolean mentions(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_movements WHERE company_id = :companyId AND product_id = :productId)
                    OR EXISTS (SELECT 1 FROM stock_transfer_lines WHERE product_id = :productId)
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(Boolean.class).single();
    }

    /** From most recent to oldest, in the order in which the stock changed. Without the lots. */
    public PageResult<StockMovement> findPage(StockMovementQuery query) {
        long total = jdbc.sql("SELECT count(*) FROM stock_movements WHERE company_id = :companyId AND product_id = :productId")
            .param("companyId", query.companyId())
            .param("productId", query.productId())
            .query(Long.class).single();
        var items = jdbc.sql("""
                SELECT m.id, m.warehouse_id, m.kind, m.quantity, m.missing, m.stock_after, m.document_id, m.document_number, m.occurred_at,
                       a.reason, COALESCE(a.notes, r.reason) AS notes
                FROM stock_movements m
                LEFT JOIN stock_adjustments a ON m.kind = 'ADJUSTMENT' AND a.id = m.document_id
                LEFT JOIN stock_revaluations r ON m.kind = 'REVALUATION' AND r.id = m.document_id
                WHERE m.company_id = :companyId AND m.product_id = :productId
                ORDER BY m.id DESC LIMIT :size OFFSET :offset
                """)
            .param("companyId", query.companyId())
            .param("productId", query.productId())
            .param("size", query.size())
            .param("offset", (long) query.page() * query.size())
            .query((resultSet, row) -> new StockMovement(resultSet.getLong("id"),
                resultSet.getObject("warehouse_id", UUID.class), StockMovementKind.valueOf(resultSet.getString("kind")),
                resultSet.getBigDecimal("quantity"), resultSet.getBigDecimal("stock_after"),
                resultSet.getObject("document_id", UUID.class), resultSet.getString("document_number"),
                resultSet.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                resultSet.getString("reason") == null ? null
                : StockAdjustmentReason.valueOf(resultSet.getString("reason")),
                resultSet.getString("notes"), resultSet.getBigDecimal("missing"), List.of()))
            .list();
        int pages = (int) ((total + query.size() - 1) / query.size());
        return new PageResult<>(items, query.page(), query.size(), total, pages);
    }
}
