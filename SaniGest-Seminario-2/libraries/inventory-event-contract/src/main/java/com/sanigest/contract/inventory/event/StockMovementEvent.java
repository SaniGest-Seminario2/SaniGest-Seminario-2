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
 */
public record StockMovementEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    long companyId,
    Source source,
    Direction direction,
    List<Line> lines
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

    /** @param quantity positive; {@link Direction} gives the direction */
    public record Line(UUID productId, BigDecimal quantity) {
        public Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(quantity, "quantity");
            if (quantity.signum() <= 0) {
                throw new IllegalArgumentException("quantity debe ser positiva");
            }
            if (quantity.stripTrailingZeros().scale() > MAX_SCALE) {
                throw new IllegalArgumentException("quantity admite como máximo " + MAX_SCALE + " decimales");
            }
        }
    }

    public StockMovementEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(direction, "direction");
        if (companyId <= 0) {
            throw new IllegalArgumentException("companyId debe ser positivo");
        }
        lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("lines no puede estar vacío");
        }
        if (lines.stream().map(Line::productId).distinct().count() != lines.size()) {
            throw new IllegalArgumentException("lines no puede repetir un producto");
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
        Map<UUID, BigDecimal> totals = new LinkedHashMap<>();
        for (Line line : lines) {
            totals.merge(line.productId(), line.quantity(), BigDecimal::add);
        }
        List<Line> grouped = totals.entrySet().stream().map(e -> new Line(e.getKey(), e.getValue())).toList();
        return new StockMovementEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, companyId, source,
            direction, grouped);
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
