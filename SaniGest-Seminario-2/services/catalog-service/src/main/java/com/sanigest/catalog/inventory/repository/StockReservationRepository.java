package com.sanigest.catalog.inventory.repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Units set aside by the invoices in progress ({@code stock_reservations}). Their lots are in {@link StockLotRepository}. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class StockReservationRepository {

    private final JdbcClient jdbc;

    public StockReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(UUID reservationId, long companyId, UUID productId, UUID warehouseId, BigDecimal quantity,
            OffsetDateTime expiresAt) {
        jdbc.sql("""
                INSERT INTO stock_reservations (reservation_id, company_id, product_id, warehouse_id, quantity,
                                                expires_at)
                VALUES (:id, :companyId, :productId, :warehouseId, :quantity, :expiresAt)
                """)
            .param("id", reservationId)
            .param("companyId", companyId)
            .param("productId", productId)
            .param("warehouseId", warehouseId)
            .param("quantity", quantity)
            .param("expiresAt", expiresAt)
            .update();
    }

    /** Units of a product set aside in a warehouse by the reservations that have not expired. */
    public BigDecimal sumReserved(UUID productId, UUID warehouseId, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(quantity), 0) FROM stock_reservations
                WHERE product_id = :id AND warehouse_id = :warehouseId AND expires_at > :now
                """)
            .param("id", productId).param("warehouseId", warehouseId).param("now", now).query(BigDecimal.class).single();
    }

    /** Whether an invoice in progress has set units aside there: its movement has not arrived yet. */
    public boolean anyActive(UUID productId, UUID warehouseId, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM stock_reservations
                               WHERE product_id = :id AND warehouse_id = :warehouseId AND expires_at > :now)
                """)
            .param("id", productId).param("warehouseId", warehouseId).param("now", now).query(Boolean.class).single();
    }

    public void deleteExpired(UUID productId, OffsetDateTime now) {
        jdbc.sql("DELETE FROM stock_reservations WHERE product_id = :id AND expires_at <= :now")
            .param("id", productId).param("now", now).update();
    }

    /** Idempotent: deleting a reservation that does not exist does nothing. */
    public void delete(long companyId, UUID reservationId) {
        jdbc.sql("DELETE FROM stock_reservations WHERE reservation_id = :id AND company_id = :companyId")
            .param("id", reservationId).param("companyId", companyId).update();
    }
}
