package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Stock movement caused by another service's document: an issued invoice (out) or a purchase
 * with the goods received, when recorded or in later receptions (in). Catalog Service applies it to the {@code current_stock} of the products that
 * track inventory.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with {@code companyId} as the partition key. The {@code eventId} is derived from the document
 * ({@link #eventIdFor}) or, if it is received in parts, from each reception ({@link #ofPart}): each one produces at most one movement, and the
 * consumer deduplicates by
 * {@code eventId}, so a redelivery (at-least-once) never moves the stock twice.
 *
 * <p>It only carries identifiers and quantities: no prices, customers or suppliers.
 *
 * @param allowNegative the company let stock go below zero when the document was issued; absent, as in the events from
 *                      before that setting, it is {@code false}
 */
public record StockMovementEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    long companyId,
    Source source,
    Direction direction,
    List<Line> lines,
    Boolean allowNegative
) implements DomainEvent {

    public static final String EVENT_TYPE = "inventory.stock.movement";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String DEFAULT_TOPIC = "inventory.stock-movements.v1";
    /** Maximum scale of a quantity (that of {@code products.current_stock}). */
    public static final int MAX_SCALE = 4;

    /** {@code IN} adds stock; {@code OUT} subtracts it. */
    public enum Direction { IN, OUT }

    /** Document that causes the movement. */
    public enum SourceType { SALES_INVOICE, PURCHASE }

    /** @param documentNumber visible number of the document, only for traceability */
    public record Source(SourceType type, UUID documentId, String documentNumber) {
        public Source {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentId, "documentId");
        }
    }

    /**
     * @param quantity positive; {@link Direction} gives the direction
     * @param warehouseId {@code null}: the company's default warehouse, as in the events from before there were several
     */
    public record Line(UUID productId, BigDecimal quantity, UUID warehouseId) {
        public Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(quantity, "quantity");
            if (quantity.signum() <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
            if (quantity.stripTrailingZeros().scale() > MAX_SCALE) {
                throw new IllegalArgumentException("quantity allows at most " + MAX_SCALE + " decimals");
            }
        }

        public Line(UUID productId, BigDecimal quantity) {
            this(productId, quantity, null);
        }

        private Line plus(Line other) {
            if (!Objects.equals(warehouseId, other.warehouseId)) {
                throw new IllegalArgumentException("a product cannot move in two warehouses at once");
            }
            return new Line(productId, quantity.add(other.quantity), warehouseId);
        }
    }

    public StockMovementEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(direction, "direction");
        allowNegative = Boolean.TRUE.equals(allowNegative);
        if (companyId <= 0) {
            throw new IllegalArgumentException("companyId must be positive");
        }
        lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("lines cannot be empty");
        }
        if (lines.stream().map(Line::productId).distinct().count() != lines.size()) {
            throw new IllegalArgumentException("lines cannot repeat a product");
        }
    }

    /**
     * Creates the event grouping the lines by product (an invoice may repeat a product on several lines).
     * The {@code eventId} is {@link #eventIdFor}{@code (source)}.
     */
    public static StockMovementEvent of(Instant occurredAt, long companyId, Source source, Direction direction,
            List<Line> lines) {
        return create(eventIdFor(source), occurredAt, companyId, source, direction, lines);
    }

    /**
     * Movement of one part of the document (a reception of the purchase): {@code source} is still the document, for
     * traceability, and the {@code eventId} is also derived from {@code partId}.
     */
    public static StockMovementEvent ofPart(Instant occurredAt, long companyId, Source source, UUID partId,
            Direction direction, List<Line> lines) {
        return create(uuid(nameOf(source) + ":" + Objects.requireNonNull(partId, "partId")), occurredAt, companyId, source,
            direction, lines);
    }

    private static StockMovementEvent create(UUID eventId, Instant occurredAt, long companyId, Source source,
            Direction direction, List<Line> lines) {
        Map<UUID, Line> totals = new LinkedHashMap<>();
        for (Line line : lines) {
            totals.merge(line.productId(), line, Line::plus);
        }
        return new StockMovementEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, companyId, source,
            direction, List.copyOf(totals.values()), false);
    }

    /** The same movement with the company's setting. It only matters going out. */
    public StockMovementEvent allowingNegative(boolean allowed) {
        return new StockMovementEvent(eventId, eventType, eventVersion, occurredAt, companyId, source, direction, lines,
            allowed);
    }

    /** Stable identifier of a document's movement: the same document always produces the same id. */
    public static UUID eventIdFor(Source source) {
        return uuid(nameOf(source));
    }

    private static String nameOf(Source source) {
        return LOGICAL_NAME + ":" + source.type() + ":" + source.documentId();
    }

    private static UUID uuid(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: all of a company's movements in order. */
    public String partitionKey() {
        return Long.toString(companyId);
    }

    @Override
    public String id() {
        return eventId.toString();
    }
}
