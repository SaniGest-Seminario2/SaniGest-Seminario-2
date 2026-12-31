package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.catalog.repository.ProductRepository;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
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
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies stock movements, each one only once.
 * <ul>
 *   <li>Each line goes to its warehouse; without one, to the default. An inactive warehouse is also accepted: the document
 *       already exists. One that is not the company's violates a foreign key and nothing of the event is applied.</li>
 *   <li>The record in {@code processed_stock_movements}, the stock update and the product's history
 *       ({@link StockHistory}) go in the same transaction: a redelivery of the same {@code eventId} changes
 *       nothing.</li>
 *   <li>Only products of the event's company that track inventory are moved; the others (services, products
 *       without tracking, unknown ids) are skipped and counted.</li>
 *   <li>One going out that exceeds the stock leaves it below zero if the company allows it
 *       ({@link StockMovementEvent#allowNegative}). Otherwise it leaves it at 0, or as it was if it was already below, and
 *       is recorded as {@code clamped}: the sale already happened and cannot be rejected here. It is a safety
 *       net: issuing reserves the stock first ({@link StockReservationService}).</li>
 *   <li>The invoice's reservation, if any, is deleted in the same transaction.</li>
 *   <li>The products are locked in id order: no deadlocks between movements.</li>
 * </ul>
 */
@Service
public class StockMovementService {

    private static final Logger log = LoggerFactory.getLogger(StockMovementService.class);

    public enum Result { APPLIED, DUPLICATE }

    private final JdbcClient jdbc;
    private final StockHistory history;
    private final StockLevels levels;
    private final Warehouses warehouses;
    private final ProductRepository products;
    private final Clock clock;

    @Autowired
    public StockMovementService(JdbcClient jdbc, StockHistory history, StockLevels levels,
            Warehouses warehouses, ProductRepository products) {
        this(jdbc, history, levels, warehouses, products, Clock.systemUTC());
    }

    StockMovementService(JdbcClient jdbc, StockHistory history, StockLevels levels, Warehouses warehouses,
            ProductRepository products, Clock clock) {
        this.jdbc = jdbc;
        this.history = history;
        this.levels = levels;
        this.warehouses = warehouses;
        this.products = products;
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
        UUID defaultWarehouse = warehouses.defaultOf(event.companyId());
        int applied = 0, skipped = 0, clamped = 0;
        List<Line> ordered = event.lines().stream().sorted(Comparator.comparing(Line::productId)).toList();
        for (Line line : ordered) {
            UUID warehouseId = line.warehouseId() == null ? defaultWarehouse : line.warehouseId();
            var current = levels.lock(event.companyId(), line.productId(), warehouseId);
            if (current.isEmpty()) {
                skipped++;
                continue;
            }
            BigDecimal next = event.direction() == Direction.IN
                ? current.get().add(line.quantity())
                : current.get().subtract(line.quantity());
            // Coming in never stops at zero: it can cover only a part of what was owed.
            if (event.direction() == Direction.OUT && !event.allowNegative() && next.signum() < 0) {
                clamped++;
                next = current.get().min(BigDecimal.ZERO);
            }
            BigDecimal total = levels.set(event.companyId(), line.productId(), warehouseId, next, now);
            history.append(event.companyId(), line.productId(), warehouseId, kind(event.source().type()),
                event.direction() == Direction.IN ? line.quantity() : line.quantity().negate(), total,
                event.source().documentId(), event.source().documentNumber(), event.occurredAt());
            applied++;
        }
        // The units going out are already deducted: their reservation stops counting in the same transaction.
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
            log.warn("Movement {} ({} {}): {} products with more units going out than in stock; not left below zero",
                event.eventId(), event.source().type(), event.source().documentId(), clamped);
        }
        log.info("Stock movement applied: eventId={} source={} {} direction={} applied={} skipped={}",
            event.eventId(), event.source().type(), event.source().documentId(), event.direction(), applied, skipped);
        return Result.APPLIED;
    }

    /** A product's history. NOT_FOUND if it does not exist in the company. */
    @Transactional(readOnly = true)
    public PageResult<StockMovement> history(StockMovementQuery query) {
        if (products.findByCompanyIdAndId(query.companyId(), query.productId()).isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductService.NOT_FOUND);
        }
        return history.page(query);
    }

    private static StockMovementKind kind(SourceType source) {
        return switch (source) {
            case PURCHASE -> StockMovementKind.PURCHASE;
            case SALES_INVOICE -> StockMovementKind.SALES_INVOICE;
        };
    }

    /** Stores an invalid message for review. Repeating it for the same coordinates does nothing. */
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
