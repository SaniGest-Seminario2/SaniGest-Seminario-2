package com.sanigest.catalog.repository;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.StockMovement;
import com.sanigest.catalog.dtos.StockMovementQuery;
import com.sanigest.catalog.enums.StockAdjustmentReason;
import com.sanigest.catalog.enums.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Historial de existencias ({@code stock_movements}, db/stock-history.sql). Solo se agregan filas: es inmutable. */
@Repository
public class StockHistory {

    private final JdbcClient jdbc;

    public StockHistory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Debe ejecutarse en la transacción que cambia las existencias: o se guardan ambos cambios o ninguno. */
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

    /** Existencias con que se registró el producto; 0 si no tenía. */
    public BigDecimal opening(long companyId, UUID productId) {
        return jdbc.sql("""
                SELECT coalesce(sum(quantity), 0) FROM stock_movements
                WHERE company_id = :companyId AND product_id = :productId AND kind IN ('INITIAL', 'OPENING')
                """)
            .param("companyId", companyId)
            .param("productId", productId)
            .query(BigDecimal.class).single();
    }

    /** Del más reciente al más antiguo, en el orden en que cambiaron las existencias. */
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
