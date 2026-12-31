package com.sanigest.catalog.inventory.repository;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stock history ({@code stock_movements}). Rows are only added: it is immutable. */
@Repository
public class StockHistory implements Inventory {

    private final JdbcClient jdbc;

    public StockHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** It must run in the transaction that changes the stock: either both changes are saved or neither is. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(long companyId, UUID productId, StockMovementKind kind, BigDecimal quantity,
            BigDecimal stockAfter, UUID documentId, String documentNumber, Instant occurredAt) {
        jdbc.sql("""
                INSERT INTO stock_movements (company_id, product_id, kind, quantity, stock_after, document_id,
                                             document_number, occurred_at)
                VALUES (:companyId, :productId, :kind, :quantity, :stockAfter, :documentId, :documentNumber, :occurredAt)
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .param("kind", kind.name())
            .param("quantity", quantity)
            .param("stockAfter", stockAfter)
            .param("documentId", documentId, java.sql.Types.OTHER)
            .param("documentNumber", documentNumber, java.sql.Types.VARCHAR)
            .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
            .update();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void productCreated(long companyId, UUID productId, BigDecimal stock, Instant createdAt) {
        if (stock.signum() > 0) {
            append(companyId, productId, StockMovementKind.INITIAL, stock, stock, null, null, createdAt);
        }
    }

    @Override
    public BigDecimal openingStock(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT coalesce(sum(quantity), 0) FROM stock_movements
                WHERE company_id = :companyId AND product_id = :productId AND kind IN ('INITIAL', 'OPENING')
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(BigDecimal.class).single();
    }

    /** From most recent to oldest, in the order in which the stock changed. */
    public PageResult<StockMovement> page(StockMovementQuery query) {
        long total = jdbc.sql("SELECT count(*) FROM stock_movements WHERE company_id = :companyId AND product_id = :productId")
            .param("companyId", query.companyId())
            .param("productId", query.productId())
            .query(Long.class).single();
        var items = jdbc.sql("""
                SELECT m.id, m.kind, m.quantity, m.stock_after, m.document_id, m.document_number, m.occurred_at,
                       a.reason, a.notes
                FROM stock_movements m
                LEFT JOIN stock_adjustments a ON m.kind = 'ADJUSTMENT' AND a.id = m.document_id
                WHERE m.company_id = :companyId AND m.product_id = :productId
                ORDER BY m.id DESC LIMIT :size OFFSET :offset
                """)
            .param("companyId", query.companyId())
            .param("productId", query.productId())
            .param("size", query.size())
            .param("offset", (long) query.page() * query.size())
            .query((rs, row) -> new StockMovement(rs.getLong("id"), StockMovementKind.valueOf(rs.getString("kind")),
                rs.getBigDecimal("quantity"), rs.getBigDecimal("stock_after"),
                rs.getObject("document_id", UUID.class), rs.getString("document_number"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("reason") == null ? null : StockAdjustmentReason.valueOf(rs.getString("reason")),
                rs.getString("notes")))
            .list();
        int pages = (int) ((total + query.size() - 1) / query.size());
        return new PageResult<>(items, query.page(), query.size(), total, pages);
    }
}
