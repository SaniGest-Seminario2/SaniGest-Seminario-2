package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Recorded purchase: a purchasing document (purchase, expense or asset) that becomes recorded, on creation or from a
 * draft. Purchasing Service always publishes it, for analytics and accounting; a record is immutable, so each
 * document produces a single event.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key. The {@code eventId} is derived
 * from the document ({@link #eventIdFor}) and the consumer deduplicates by {@code eventId}.
 *
 * <p>An expense ({@link Type#EXPENSE}) has no lines: its amount is in the totals and it carries
 * {@code expenseCategory}.
 * An asset carries {@code assetCategory}. Dates in ISO-8601 ({@code yyyy-MM-dd}) and amounts as decimal text with two
 * decimals; quantities and unit costs, as unrounded decimal text.
 */
public record PurchaseRecordedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "purchasing.purchase.recorded";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "PURCHASE";
    public static final String DEFAULT_TOPIC = "purchasing.purchases.v1";

    public enum Type { PURCHASE, EXPENSE, ASSET }

    public enum PaymentCondition { CASH, CREDIT }

    /** Reception of the goods; only informative outside {@link Type#PURCHASE}. */
    public enum ReceptionStatus { PENDING, PARTIAL, COMPLETE }

    /**
     * @param dueDate          {@code null} in cash purchases
     * @param receptionStatus  {@code null} if the document does not record it
     * @param expenseCategory  name of the expense category; {@code null} outside {@link Type#EXPENSE}
     * @param assetCategory    name of the asset category; {@code null} outside {@link Type#ASSET}
     * @param createdBy        user who recorded the document
     * @param extraCost what it costs besides the amount without ITBIS (selective tax, other fees, legal tip and ITBIS
     *                         taken to cost); {@code null} in earlier events, which means zero
     * @param itbisDeductible   ITBIS that can be credited: {@code itbis} without {@code itbisToCost}. This one and the next
     *                         are {@code null} in earlier events, which means unknown
     * @param itbisProportional part of {@code itbisDeductible} whose acceptance is decided when filing
     * @param itbisToCost       ITBIS taken to cost
     */
    public record Data(
        UUID purchaseId,
        long companyId,
        String number,
        Type type,
        String documentDate,
        String dueDate,
        PaymentCondition paymentCondition,
        ReceptionStatus receptionStatus,
        UUID supplierId,
        String expenseCategory,
        String assetCategory,
        UUID createdBy,
        String subtotal,
        String discount,
        String itbis,
        String total,
        List<Line> lines,
        String extraCost,
        String itbisDeductible,
        String itbisProportional,
        String itbisToCost,
        String selectiveTax,
        String otherTaxes,
        String legalTip
    ) {
        public Data {
            Objects.requireNonNull(purchaseId, "purchaseId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentDate, "documentDate");
            Objects.requireNonNull(paymentCondition, "paymentCondition");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(createdBy, "createdBy");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
        }

        @Override
        public String toString() {
            return "Data[purchaseId=" + purchaseId + ", companyId=" + companyId + ", type=" + type + "]";
        }
    }

    /**
     * @param productId   catalog product; {@code null} in descriptive lines (assets)
     * @param productName product name when recorded; {@code null} if there is no product
     * @param description free description of the line; {@code null} if it has none
     * @param categoryId  category of the product when the line was saved; {@code null} if there is no product, if it had no
     *                    category or if unknown, in the events from before it was added
     */
    public record Line(
        UUID productId,
        String productName,
        String description,
        String quantity,
        String unitCost,
        String subtotal,
        String discount,
        String itbis,
        String total,
        UUID categoryId
    ) {
        public Line {
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitCost, "unitCost");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
        }
    }

    public PurchaseRecordedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static PurchaseRecordedEvent of(Instant occurredAt, Data data) {
        return new PurchaseRecordedEvent(eventIdFor(data.purchaseId()), EVENT_TYPE, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.purchaseId().toString(), data);
    }

    /** Stable identifier: the same document always produces the same id. */
    public static UUID eventIdFor(UUID purchaseId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + purchaseId).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the company, to preserve the order of its purchases. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "PurchaseRecordedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
