package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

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
 * <p>It carries no sale prices or suppliers, and of the customer only the id. What is bought says what it cost ({@link Line#cost}).
 *
 * @param allowNegative the company let stock go below zero when the document was issued; absent, as in the events from
 *                      before that setting, it is {@code false}
 * @param documentDate  business date of what moved the goods: that of the part, if there is one. {@code null} in the events
 *                      from before it existed, like the two that follow
 * @param partId        credit note, reception or supplier note; {@code null} if it is the document itself
 * @param partNumber    its visible number, only for traceability
 * @param customerId    who the invoice is for, to know who has each serial number; {@code null} in a purchase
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
    Boolean allowNegative,
    LocalDate documentDate,
    UUID partId,
    String partNumber,
    UUID customerId
) implements DomainEvent {

    public static final String EVENT_TYPE = "inventory.stock.movement";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String DEFAULT_TOPIC = "inventory.stock-movements.v1";
    /** Maximum scale of a quantity (that of {@code products.current_stock}). */
    public static final int MAX_SCALE = 4;
    private static final int MONEY_SCALE = 2;
    private static final int MAX_LOT = 60;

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
     * @param cost what all of {@code quantity} cost, to the cent: a unit cost would have to be rounded and the parts of a
     *             document would not add up to it. Only in what a purchase brings in; {@code null}: not known
     * @param lots which ones the document says; what they do not cover, Catalog Service decides. Empty in the events from
     *             before there were lots
     */
    public record Line(UUID productId, BigDecimal quantity, UUID warehouseId, BigDecimal cost, List<Lot> lots) {
        public Line {
            lots = lots == null ? List.of() : List.copyOf(lots);
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(quantity, "quantity");
            if (quantity.signum() <= 0) {
                throw new IllegalArgumentException("quantity must be positive");
            }
            if (quantity.stripTrailingZeros().scale() > MAX_SCALE) {
                throw new IllegalArgumentException("quantity allows at most " + MAX_SCALE + " decimals");
            }
            if (cost != null && (cost.signum() < 0 || cost.stripTrailingZeros().scale() > MONEY_SCALE)) {
                throw new IllegalArgumentException("cost must be an amount, not negative");
            }
            if (lots.stream().map(Lot::quantity).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(quantity) > 0) {
                throw new IllegalArgumentException("the lots cannot exceed the quantity");
            }
        }

        public Line(UUID productId, BigDecimal quantity) {
            this(productId, quantity, null, null, List.of());
        }

        public Line(UUID productId, BigDecimal quantity, UUID warehouseId) {
            this(productId, quantity, warehouseId, null, List.of());
        }

        public Line(UUID productId, BigDecimal quantity, UUID warehouseId, BigDecimal cost) {
            this(productId, quantity, warehouseId, cost, List.of());
        }

        /** The same line, all of it of one lot; {@code null}: the document does not say which. */
        public Line ofLot(String lot, LocalDate expiresOn) {
            return new Line(productId, quantity, warehouseId, cost,
                lot == null ? List.of() : List.of(new Lot(lot, expiresOn, quantity)));
        }

        /** The same line with a serial number for each unit: each one is a lot of a single unit. */
        public Line ofSerials(List<String> serials) {
            return new Line(productId, quantity, warehouseId, cost,
                serials.stream().map(serial -> new Lot(serial, null, BigDecimal.ONE)).toList());
        }

        private Line plus(Line other) {
            if (!Objects.equals(warehouseId, other.warehouseId)) {
                throw new IllegalArgumentException("a product cannot move in two warehouses at once");
            }
            // If the cost of a part is not known, neither is that of the whole.
            return new Line(productId, quantity.add(other.quantity), warehouseId,
                cost == null || other.cost == null ? null : cost.add(other.cost), join(lots, other.lots));
        }

        private static List<Lot> join(List<Lot> some, List<Lot> others) {
            Map<String, Lot> joined = new LinkedHashMap<>();
            Stream.concat(some.stream(), others.stream()).forEach(lot -> joined.merge(lot.lot(), lot, Lot::plus));
            return List.copyOf(joined.values());
        }
    }

    /**
     * Units of a lot.
     *
     * @param expiresOn the last day on which it can be sold; {@code null}: the document does not say it
     */
    public record Lot(String lot, LocalDate expiresOn, BigDecimal quantity) {
        public Lot {
            if (lot == null || lot.isBlank() || lot.length() > MAX_LOT) {
                throw new IllegalArgumentException("lot must have between 1 and " + MAX_LOT + " characters");
            }
            if (quantity == null || quantity.signum() <= 0) {
                throw new IllegalArgumentException("the quantity of a lot must be positive");
            }
        }

        private Lot plus(Lot other) {
            return new Lot(lot, other.expiresOn == null ? expiresOn : other.expiresOn, quantity.add(other.quantity));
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
        return create(eventIdFor(source), occurredAt, companyId, source, direction, lines, null, null);
    }

    /**
     * Movement of one part of the document (a reception of the purchase): {@code source} is still the document, for
     * traceability, and the {@code eventId} is also derived from {@code partId}.
     */
    public static StockMovementEvent ofPart(Instant occurredAt, long companyId, Source source, UUID partId,
            String partNumber, Direction direction, List<Line> lines) {
        return create(requireUuid(nameOf(source) + ":" + Objects.requireNonNull(partId, "partId")), occurredAt,
            companyId, source,
            direction, lines, partId, partNumber);
    }

    private static StockMovementEvent create(UUID eventId, Instant occurredAt, long companyId, Source source,
            Direction direction, List<Line> lines, UUID partId, String partNumber) {
        Map<UUID, Line> totals = new LinkedHashMap<>();
        for (Line line : lines) {
            totals.merge(line.productId(), line, Line::plus);
        }
        return new StockMovementEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, companyId, source,
            direction, List.copyOf(totals.values()), false, null, partId, partNumber, null);
    }

    /** The same movement with the company's setting. It only matters going out. */
    public StockMovementEvent allowingNegative(boolean allowed) {
        return new StockMovementEvent(eventId, eventType, eventVersion, occurredAt, companyId, source, direction, lines,
            allowed, documentDate, partId, partNumber, customerId);
    }

    /** The same movement with the business date of its document. */
    public StockMovementEvent datedOn(LocalDate date) {
        return new StockMovementEvent(eventId, eventType, eventVersion, occurredAt, companyId, source, direction, lines,
            allowNegative, date, partId, partNumber, customerId);
    }

    /** The same movement with the customer of its invoice. */
    public StockMovementEvent soldTo(UUID customer) {
        return new StockMovementEvent(eventId, eventType, eventVersion, occurredAt, companyId, source, direction, lines,
            allowNegative, documentDate, partId, partNumber, customer);
    }

    /** Stable identifier of a document's movement: the same document always produces the same id. */
    public static UUID eventIdFor(Source source) {
        return requireUuid(nameOf(source));
    }

    private static String nameOf(Source source) {
        return LOGICAL_NAME + ":" + source.type() + ":" + source.documentId();
    }

    private static UUID requireUuid(String name) {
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
