package com.sanigest.catalog.service;

import com.sanigest.catalog.dtos.StockReservation;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aparta existencias antes de emitir una factura, para que dos emisiones simultáneas no vendan las mismas unidades.
 * <ul>
 *   <li>Bloquea los productos en orden de id, igual que {@link StockMovementService}: las reservas y los movimientos de
 *       un producto se aplican de uno en uno y sin interbloqueos.</li>
 *   <li>Disponible = {@code current_stock} − reservas vigentes de otras facturas. {@code current_stock} no cambia hasta
 *       que llega el movimiento, que borra la reserva en su misma transacción.</li>
 *   <li>El {@code ttl} solo importa si Billing no pudo ni emitir ni liberar (caída a mitad). Debe superar el retraso
 *       tolerable de Kafka: una reserva caducada antes de su movimiento vuelve a permitir la sobreventa.</li>
 * </ul>
 */
@Service
public class StockReservationService {

    private final JdbcClient jdbc;
    private final Duration ttl;

    public StockReservationService(JdbcClient jdbc, @Value("${catalog.stock-reservation.ttl:24h}") Duration ttl) {
        this.jdbc = jdbc;
        this.ttl = ttl;
    }

    /**
     * Todo o nada. Los productos que no controlan existencias o no son de la empresa se omiten, como en el movimiento.
     *
     * @return lo disponible de cada producto que no alcanza; vacío si quedó reservado
     */
    @Transactional
    public Map<UUID, BigDecimal> reserve(StockReservation reservation) {
        var stocks = new LinkedHashMap<UUID, BigDecimal>();
        new TreeMap<>(reservation.quantities()).keySet().forEach(productId -> jdbc.sql("""
                SELECT current_stock FROM products
                WHERE id = :id AND company_id = :companyId AND track_inventory AND current_stock IS NOT NULL
                FOR UPDATE
                """)
            .param("id", productId)
            .param("companyId", reservation.companyId())
            .query(BigDecimal.class).optional()
            .ifPresent(stock -> stocks.put(productId, stock)));

        // Con los productos bloqueados: un reintento tardío no aparta de nuevo lo que su movimiento ya descontó.
        if (alreadyApplied(reservation.id())) {
            return Map.of();
        }
        release(reservation.companyId(), reservation.id());
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        var shortages = new LinkedHashMap<UUID, BigDecimal>();
        stocks.forEach((productId, stock) -> {
            jdbc.sql("DELETE FROM stock_reservations WHERE product_id = :id AND expires_at <= :now")
                .param("id", productId).param("now", now).update();
            BigDecimal reserved = jdbc.sql("""
                    SELECT COALESCE(SUM(quantity), 0) FROM stock_reservations WHERE product_id = :id
                    """)
                .param("id", productId).query(BigDecimal.class).single();
            BigDecimal available = stock.subtract(reserved).max(BigDecimal.ZERO);
            if (reservation.quantities().get(productId).compareTo(available) > 0) {
                shortages.put(productId, available);
            }
        });
        if (shortages.isEmpty()) {
            stocks.keySet().forEach(productId -> jdbc.sql("""
                    INSERT INTO stock_reservations (reservation_id, company_id, product_id, quantity, expires_at)
                    VALUES (:id, :companyId, :productId, :quantity, :expiresAt)
                    """)
                .param("id", reservation.id())
                .param("companyId", reservation.companyId())
                .param("productId", productId)
                .param("quantity", reservation.quantities().get(productId))
                .param("expiresAt", now.plus(ttl))
                .update());
        }
        return shortages;
    }

    /** Idempotente: liberar una reserva que no existe no hace nada. */
    @Transactional
    public void release(long companyId, UUID reservationId) {
        jdbc.sql("DELETE FROM stock_reservations WHERE reservation_id = :id AND company_id = :companyId")
            .param("id", reservationId).param("companyId", companyId).update();
    }

    private boolean alreadyApplied(UUID eventId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM processed_stock_movements WHERE event_id = :id)")
            .param("id", eventId).query(Boolean.class).single();
    }
}
