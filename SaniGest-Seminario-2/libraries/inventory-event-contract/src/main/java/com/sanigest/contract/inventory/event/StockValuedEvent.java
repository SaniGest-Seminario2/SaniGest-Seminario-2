package com.sanigest.contract.inventory.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What a document did to the value of the stock, for the accounting. Catalog Service publishes one per document, in the
 * transaction that moves the units: a redelivery repeats the {@code eventId}.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with {@code companyId} as the partition key. It carries costs, never sale
 * prices, customers or suppliers.
 */
public record StockValuedEvent(UUID eventId, String eventType, int eventVersion, Instant occurredAt, Data data)
        implements DomainEvent {

    public static final String EVENT_TYPE = "inventory.stock.valued";
    public static final int EVENT_VERSION = 1;
    public static final String DEFAULT_TOPIC = "inventory.valued-movements.v1";
    public static final String AGGREGATE_TYPE = "STOCK_VALUE";

    /** Why the units or their value changed. */
    public enum Kind { INITIAL, PURCHASE, SALE, CUSTOMER_RETURN, SUPPLIER_RETURN, ADJUSTMENT, REVALUATION }

    /**
     * @param documentId   purchase, invoice, adjustment or revaluation; {@code null} in {@code INITIAL}. A return keeps
     *                     that of the invoice or the purchase
     * @param partId       credit note, reception or supplier note; {@code null} if it is the document itself
     * @param documentDate business date
     */
    public record Data(long companyId, Kind kind, UUID documentId, String documentNumber, UUID partId, String partNumber,
            LocalDate documentDate, List<Line> lines) {
        public Data {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(documentDate, "documentDate");
            lines = List.copyOf(lines);
            if (companyId <= 0) throw new IllegalArgumentException("companyId must be positive");
            if (lines.isEmpty()) throw new IllegalArgumentException("lines cannot be empty");
        }
    }

    /**
     * @param quantity       signed; zero if only the value changed
     * @param unitCost       that of the units that moved
     * @param value          signed: what the stock gained
     * @param costDifference what the units owed ended up costing over what was charged when they were sold; it can be
     *                       negative. It belongs to the cost of sales: {@code value} does not include it
     * @param categoryId     category of the product when the units moved; {@code null} if it had none or if unknown, in the
     *                       events from before it was added
     */
    public record Line(long movementId, UUID productId, UUID warehouseId, BigDecimal quantity, BigDecimal unitCost,
            BigDecimal value, BigDecimal costDifference, UUID categoryId) {
        public Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(warehouseId, "warehouseId");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitCost, "unitCost");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(costDifference, "costDifference");
        }
    }

    public StockValuedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(data, "data");
    }

    public static StockValuedEvent of(Instant occurredAt, Data data) {
        return new StockValuedEvent(UUID.randomUUID(), EVENT_TYPE, EVENT_VERSION, occurredAt, data);
    }

    /** Partition key: a company's movements in order. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Without costs. */
    @Override
    public String toString() {
        return "StockValuedEvent[eventId=" + eventId + ", kind=" + data.kind() + ", documentId=" + data.documentId() + "]";
    }
}
