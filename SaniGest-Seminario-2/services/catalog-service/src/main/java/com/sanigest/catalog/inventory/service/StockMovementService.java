package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.PostedMovement;
import com.sanigest.catalog.inventory.dtos.StockEntry;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.messaging.StockValueOutbox;
import com.sanigest.catalog.inventory.policy.BusinessDay;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.StockLots;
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
import java.util.ArrayList;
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
 *       ({@link StockMovementEvent#allowNegative}). Otherwise only what there was moves: it leaves it at 0, or as it was if
 *       it was already below, and the history says how many were missing ({@code clamped}): the sale already happened and cannot be rejected here. It is a safety
 *       net: issuing reserves the stock first ({@link StockReservationService}).</li>
 *   <li>What a purchase brings in is worth what it cost; what a customer returns, what it cost when it was sold; the rest
 *       moves at the average ({@link StockLedger}).</li>
 *   <li>A product controlled by lot never goes below zero, and a sale takes the lots that its reservation set aside. What a
 *       purchase brings in enters the lots it says, with their expiry date.</li>
 *   <li>One controlled by serial number moves like one by lot, and each serial follows it: which purchase brought it, and who has
 *       it with which warranty ({@link com.sanigest.catalog.inventory.repository.StockSerials}).</li>
 *   <li>The invoice's reservation, if any, is deleted in the same transaction.</li>
 *   <li>What it did to the value of the stock goes to the outbox, for the accounting ({@link StockValueOutbox}).</li>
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
    private final StockLots lots;
    private final StockLedger ledger;
    private final Warehouses warehouses;
    private final ProductRepository products;
    private final StockValueOutbox valued;
    private final Clock clock;

    @Autowired
    public StockMovementService(JdbcClient jdbc, StockHistory history, StockLevels levels, StockLots lots, StockLedger ledger,
            Warehouses warehouses, ProductRepository products, StockValueOutbox valued) {
        this(jdbc, history, levels, lots, ledger, warehouses, products, valued, Clock.systemUTC());
    }

    StockMovementService(JdbcClient jdbc, StockHistory history, StockLevels levels, StockLots lots, StockLedger ledger,
            Warehouses warehouses, ProductRepository products, StockValueOutbox valued, Clock clock) {
        this.jdbc = jdbc;
        this.history = history;
        this.levels = levels;
        this.lots = lots;
        this.ledger = ledger;
        this.warehouses = warehouses;
        this.products = products;
        this.valued = valued;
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
        int skipped = 0, clamped = 0;
        var posted = new ArrayList<PostedMovement>();
        List<Line> ordered = event.lines().stream().sorted(Comparator.comparing(Line::productId)).toList();
        for (Line line : ordered) {
            UUID warehouseId = line.warehouseId() == null ? defaultWarehouse : line.warehouseId();
            var current = levels.lock(event.companyId(), line.productId(), warehouseId);
            if (current.isEmpty()) {
                skipped++;
                continue;
            }
            var entry = event.direction() == Direction.IN ? in(event, line, warehouseId)
                : out(event, line, warehouseId, current.get());
            posted.add(ledger.post(entry, current.get(), now));
            if (entry.missing() != null) {
                clamped++;
            }
        }
        valued.recorded(posted);
        // The units going out are already deducted: their reservation stops counting in the same transaction.
        jdbc.sql("DELETE FROM stock_reservations WHERE reservation_id = :id AND company_id = :companyId")
            .param("id", event.eventId()).param("companyId", event.companyId()).update();
        jdbc.sql("""
                UPDATE processed_stock_movements
                SET applied_lines = :applied, skipped_lines = :skipped, clamped_lines = :clamped
                WHERE event_id = :id
                """)
            .param("applied", posted.size()).param("skipped", skipped).param("clamped", clamped)
            .param("id", event.eventId())
            .update();
        if (clamped > 0) {
            log.warn("Movement {} ({} {}): {} products with more units going out than in stock; not left below zero",
                event.eventId(), event.source().type(), event.source().documentId(), clamped);
        }
        log.info("Stock movement applied: eventId={} source={} {} direction={} applied={} skipped={}",
            event.eventId(), event.source().type(), event.source().documentId(), event.direction(), posted.size(), skipped);
        return Result.APPLIED;
    }

    /** A product's history, with the lots of each movement. NOT_FOUND if it does not exist in the company. */
    @Transactional(readOnly = true)
    public PageResult<StockMovement> history(StockMovementQuery query) {
        if (products.findByCompanyIdAndId(query.companyId(), query.productId()).isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductService.NOT_FOUND);
        }
        var page = history.page(query);
        var moved = lots.ofMovements(page.items().stream().map(StockMovement::id).toList());
        return new PageResult<>(page.items().stream().map(m -> m.withLots(moved.getOrDefault(m.id(), List.of()))).toList(),
            page.page(), page.size(), page.totalElements(), page.totalPages());
    }

    /** It never stops at zero: it can cover only a part of what was owed. */
    private StockEntry in(StockMovementEvent event, Line line, UUID warehouseId) {
        if (event.source().type() == SourceType.PURCHASE) {
            if (lots.tracks(line.productId())) {
                line.lots().forEach(lot -> lots.define(line.productId(), lot.lot(), lot.expiresOn()));
            }
            return entry(event, line, warehouseId, StockMovementKind.PURCHASE, line.quantity(), null, line.cost())
                .withLots(lotsOf(line));
        }
        var sold = history.soldIn(event.companyId(), line.productId(), event.source().documentId()).orElse(null);
        return entry(event, line, warehouseId, StockMovementKind.CUSTOMER_RETURN, line.quantity(), null,
            levels.value(line.productId()).costOfReturn(line.quantity(), sold)).withLots(lotsOf(line));
    }

    private StockEntry out(StockMovementEvent event, Line line, UUID warehouseId, BigDecimal onHand) {
        var kind = event.source().type() == SourceType.PURCHASE ? StockMovementKind.SUPPLIER_RETURN : StockMovementKind.SALE;
        BigDecimal moved = event.allowNegative() && !lots.tracks(line.productId()) ? line.quantity() : line.quantity().min(onHand.max(BigDecimal.ZERO));
        BigDecimal missing = line.quantity().subtract(moved);
        var reserved = lots.reservedBy(event.eventId(), line.productId());
        return entry(event, line, warehouseId, kind, moved.negate(), missing.signum() == 0 ? null : missing, null)
            .withLots(reserved.isEmpty() ? lotsOf(line) : reserved);
    }

    private static List<LotQuantity> lotsOf(Line line) {
        return line.lots().stream().map(lot -> new LotQuantity(lot.lot(), lot.quantity())).toList();
    }

    private static StockEntry entry(StockMovementEvent event, Line line, UUID warehouseId, StockMovementKind kind,
            BigDecimal quantity, BigDecimal missing, BigDecimal cost) {
        return new StockEntry(event.companyId(), line.productId(), warehouseId, kind, quantity, missing, cost,
            new StockEntry.Document(event.source().documentId(), event.source().documentNumber(), event.partId(),
                event.partNumber(), event.customerId()),
            event.documentDate() == null ? BusinessDay.of(event.occurredAt()) : event.documentDate(), event.occurredAt());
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
