package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Credit note issued on a sale: what has to be subtracted from it. It goes through the same topic as
 * {@link SaleRecordedEvent}, with the same partition key. The consumer deduplicates by {@code eventId} and must not
 * assume that the sale has already arrived.
 *
 * <p>No personal data. Positive amounts, as decimal text with two decimals; quantities, unrounded.
 *
 * <p>What is marked as "unknown" is {@code null} in the events from before it was added: it does not mean zero.
 */
public record SaleCreditedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.sale.credited";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;

    /**
     * The note first lowers the invoice's balance and refunds what exceeds it. What the customer had withheld never came in, so
     * it is not refunded: it is what is left of {@code total} after {@code balanceReduced} and {@code refunded}.
     *
     * @param saleId          the credited invoice
     * @param balanceReduced  what the receivable goes down; {@code null} if unknown
     * @param refunded        money given back; {@code null} if unknown
     * @param refundMethod    {@code null} if nothing was refunded or it is unknown
     * @param refundAccountId money account it came out of; {@code null} like {@code refundMethod}
     * @param restocked       the products went back to the warehouse; {@code null} if unknown
     * @param itbisExcluded   issued more than 30 days after the invoice: it does not return the ITBIS; {@code null} if unknown
     * @param legalTip        part of the total, like the other two; {@code null} if unknown
     * @param selectiveTax    {@code null} if unknown
     * @param otherTaxes      {@code null} if unknown
     */
    public record Data(
        UUID creditNoteId,
        UUID saleId,
        long companyId,
        String number,
        String creditDate,
        String subtotal,
        String discount,
        String itbis,
        String total,
        List<Line> lines,
        String balanceReduced,
        String refunded,
        SaleRecordedEvent.PaymentMethod refundMethod,
        UUID refundAccountId,
        Boolean restocked,
        Boolean itbisExcluded,
        String legalTip,
        String selectiveTax,
        String otherTaxes
    ) {
        public Data {
            Objects.requireNonNull(creditNoteId, "creditNoteId");
            Objects.requireNonNull(saleId, "saleId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(creditDate, "creditDate");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("A credit note has at least one line");
            }
        }
    }

    /**
     * @param saleLine position of the line in the sale, from 1
     * @param itemType {@code null} if unknown
     */
    public record Line(int saleLine, String quantity, String subtotal, String discount, String itbis, String total,
            SaleRecordedEvent.ItemType itemType) {
        public Line {
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
        }
    }

    public SaleCreditedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SaleCreditedEvent of(Instant occurredAt, Data data) {
        return new SaleCreditedEvent(
            UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + data.creditNoteId()).getBytes(StandardCharsets.UTF_8)), EVENT_TYPE,
            EVENT_VERSION, occurredAt, SaleRecordedEvent.AGGREGATE_TYPE, data.saleId().toString(), data);
    }

    /** Partition key: the company, like its sales. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "SaleCreditedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
