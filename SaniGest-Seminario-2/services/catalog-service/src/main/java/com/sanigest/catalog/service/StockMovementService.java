package com.sanigest.catalog.service;

import com.sanigest.catalog.enums.StockMovementKind;
import com.sanigest.catalog.repository.StockHistory;
import com.sanigest.contract.inventory.event.StockMovementEvent;
import com.sanigest.contract.inventory.event.StockMovementEvent.Direction;
import com.sanigest.contract.inventory.event.StockMovementEvent.Line;
import com.sanigest.contract.inventory.event.StockMovementEvent.SourceType;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Aplica movimientos de existencias a {@code products.current_stock}, cada uno una sola vez.
 * <ul>
 *   <li>El registro en {@code processed_stock_movements}, la actualización de stock y el historial del producto
 *       ({@link StockHistory}) van en la misma transacción: una reentrega del mismo {@code eventId} no cambia nada.</li>
 *   <li>Solo se mueven productos de la empresa del evento que controlan inventario; los demás (servicios, productos
 *       sin control, ids desconocidos) se omiten y se cuentan.</li>
 *   <li>Una salida mayor que las existencias deja el stock en 0 ({@code current_stock >= 0} es una restricción de la
 *       tabla) y se registra como {@code clamped}: la venta ya ocurrió y no se puede rechazar aquí. Es una red de
 *       seguridad: la emisión reserva antes las existencias ({@link StockReservationService}).</li>
 *   <li>La reserva de la factura, si la hay, se borra en la misma transacción.</li>
 *   <li>Cada fila se bloquea en orden de id (sin interbloqueos entre movimientos) y la actualización incrementa
 *       {@code version}, así que una edición concurrente desde la ficha falla por concurrencia optimista en lugar de
 *       pisar las existencias.</li>
 * </ul>
 */
@Service
public class StockMovementService {

    private static final Logger log = LoggerFactory.getLogger(StockMovementService.class);

    public enum Result { APPLIED, DUPLICATE }

    private final JdbcClient jdbc;
    private final StockHistory history;
    private final Clock clock;

    @Autowired
    public StockMovementService(JdbcClient jdbc, StockHistory history) {
        this(jdbc, history, Clock.systemUTC());
    }

    StockMovementService(JdbcClient jdbc, StockHistory history, Clock clock) {
        this.jdbc = jdbc;
        this.history = history;
        this.clock = clock;
    }

    @Transactional
    public Result apply(StockMovementEvent event) {
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        boolean first = jdbc.sql("""
                INSERT INTO processed_stock_movements (event_id, company_id, source_type, source_id, direction,
                                                       applied_lines, skipped_lines, clamped_lines, processed_at)
                VALUES (:id, :companyId, :sourceType, :sourceId, :direction, 0, 0, 0, :now)
                ON CONFLICT (event_id) DO NOTHING
                """)
            .param("id", event.eventId())
            .param("companyId", event.companyId())
            .param("sourceType", event.source().type().name())
            .param("sourceId", event.source().documentId())
            .param("direction", event.direction().name())
            .param("now", now)
            .update() == 1;
        if (!first) {
            return Result.DUPLICATE;
        }
        int applied = 0, skipped = 0, clamped = 0;
        List<Line> ordered = event.lines().stream().sorted(Comparator.comparing(Line::productId)).toList();
        for (Line line : ordered) {
            var current = jdbc.sql("""
                    SELECT current_stock FROM products
                    WHERE id = :id AND company_id = :companyId AND track_inventory AND current_stock IS NOT NULL
                    FOR UPDATE
                    """)
                .param("id", line.productId())
                .param("companyId", event.companyId())
                .query(BigDecimal.class)
                .optional();
            if (current.isEmpty()) {
                skipped++;
                continue;
            }
            BigDecimal next = event.direction() == Direction.IN
                ? current.get().add(line.quantity())
                : current.get().subtract(line.quantity());
            if (next.signum() < 0) {
                clamped++;
                next = BigDecimal.ZERO;
            }
            jdbc.sql("UPDATE products SET current_stock = :stock, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("stock", next)
                .param("now", now)
                .param("id", line.productId())
                .update();
            history.append(event.companyId(), line.productId(), kind(event.source().type()),
                event.direction() == Direction.IN ? line.quantity() : line.quantity().negate(), next,
                event.source().documentId(), event.source().documentNumber(), event.occurredAt());
            applied++;
        }
        // La salida ya está descontada: su reserva deja de contar en la misma transacción.
        jdbc.sql("DELETE FROM stock_reservations WHERE reservation_id = :id AND company_id = :companyId")
            .param("id", event.eventId()).param("companyId", event.companyId()).update();
        jdbc.sql("""
                UPDATE processed_stock_movements
                SET applied_lines = :applied, skipped_lines = :skipped, clamped_lines = :clamped
                WHERE event_id = :id
                """)
            .param("applied", applied).param("skipped", skipped).param("clamped", clamped)
            .param("id", event.eventId())
            .update();
        if (clamped > 0) {
            log.warn("Movimiento {} ({} {}): {} productos con salida mayor que sus existencias; quedaron en 0",
                event.eventId(), event.source().type(), event.source().documentId(), clamped);
        }
        log.info("Movimiento de stock aplicado: eventId={} source={} {} direction={} aplicadas={} omitidas={}",
            event.eventId(), event.source().type(), event.source().documentId(), event.direction(), applied, skipped);
        return Result.APPLIED;
    }

    private static StockMovementKind kind(SourceType source) {
        return switch (source) {
            case PURCHASE -> StockMovementKind.PURCHASE;
            case SALES_INVOICE -> StockMovementKind.SALES_INVOICE;
        };
    }

    /** Guarda un mensaje inválido para revisión. Repetirlo para las mismas coordenadas no hace nada. */
    @Transactional
    public void quarantine(String topic, int partition, long offset, String eventId, String reason) {
        jdbc.sql("""
                INSERT INTO rejected_stock_messages (topic, partition_no, kafka_offset, event_id, reason, received_at)
                VALUES (:topic, :partition, :offset, :eventId, :reason, :now)
                ON CONFLICT DO NOTHING
                """)
            .param("topic", topic)
            .param("partition", partition)
            .param("offset", offset)
            .param("eventId", eventId == null || eventId.length() > 100 ? null : eventId)
            .param("reason", reason.length() > 200 ? reason.substring(0, 200) : reason)
            .param("now", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC))
            .update();
    }
}
