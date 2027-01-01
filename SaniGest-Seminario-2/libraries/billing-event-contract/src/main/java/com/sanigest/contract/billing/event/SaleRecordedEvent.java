package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Recorded sale: an invoice that becomes issued (on creation or from a draft). Billing Service always publishes it, for
 * analytics (Analytics Service) and accounting; an issued invoice is immutable, so a sale produces a single event.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key: the consumer receives each
 * company's sales in order. The {@code eventId} is derived from the invoice ({@link #eventIdFor}) and the consumer
 * deduplicates by {@code eventId}.
 *
 * <p>No personal data: the customer goes only by id (no name, RNC or email). Dates in ISO-8601 ({@code yyyy-MM-dd}) and
 * amounts as decimal text with two decimals; quantities and unit prices, as unrounded decimal text.
 *
 * <p>What is marked as "unknown" is {@code null} in the events from before it was added: it does not mean zero.
 */
public record SaleRecordedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.sale.recorded";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "SALES_INVOICE";
    public static final String DEFAULT_TOPIC = "billing.sales.v1";

    public enum PaymentCondition { CASH, CREDIT }

    /** Fiscal receipt: B02, B01, B14 and B15, or their electronic equivalents. */
    public enum ReceiptType { CONSUMIDOR_FINAL, CREDITO_FISCAL, REGIMEN_ESPECIAL, GUBERNAMENTAL }

    public enum ItemType { PRODUCT, SERVICE }

    public enum PaymentMethod { CASH, TRANSFER, CARD, CHECK }

    /**
     * @param dueDate    {@code null} in cash sales
     * @param createdBy  user who recorded the invoice
     * @param paymentMethod {@code null} in credit sales, in cash ones that did not record it and if unknown
     * @param accountId     money account that received it; {@code null} like {@code paymentMethod}
     * @param legalTip      part of the total, like the other two; {@code null} if unknown
     * @param selectiveTax  {@code null} if unknown
     * @param otherTaxes    {@code null} if unknown
     */
    public record Data(
        UUID saleId,
        long companyId,
        String number,
        String issueDate,
        String dueDate,
        PaymentCondition paymentCondition,
        ReceiptType receiptType,
        UUID customerId,
        UUID createdBy,
        String subtotal,
        String discount,
        String itbis,
        String total,
        List<Line> lines,
        PaymentMethod paymentMethod,
        UUID accountId,
        String legalTip,
        String selectiveTax,
        String otherTaxes
    ) {
        public Data {
            Objects.requireNonNull(saleId, "saleId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(issueDate, "issueDate");
            Objects.requireNonNull(paymentCondition, "paymentCondition");
            Objects.requireNonNull(receiptType, "receiptType");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(createdBy, "createdBy");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("A sale has at least one line");
            }
        }

        @Override
        public String toString() {
            return "Data[saleId=" + saleId + ", companyId=" + companyId + ", lines=" + lines.size() + "]";
        }
    }

    /**
     * Line as it ended up on the invoice: item name at the time of the sale and amounts already calculated.
     *
     * @param itbisRate   percentage; {@code null} if unknown
     * @param itbisExempt tells an exempt line from one taxed at rate 0; {@code null} if unknown
     * @param categoryId  category of the item when the line was saved; {@code null} if it had none or if unknown
     * @param parentId    item it was a variant of when the line was saved; {@code null} if it was not one or if unknown
     * @param parentName  name of that item then; {@code null} like {@code parentId}
     */
    public record Line(
        UUID productId,
        String productName,
        ItemType itemType,
        String quantity,
        String unitPrice,
        String subtotal,
        String discount,
        String itbis,
        String total,
        String itbisRate,
        Boolean itbisExempt,
        UUID categoryId,
        UUID parentId,
        String parentName
    ) {
        public Line {
            Objects.requireNonNull(productId, "productId");
            Objects.requireNonNull(productName, "productName");
            Objects.requireNonNull(itemType, "itemType");
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitPrice, "unitPrice");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
        }
    }

    public SaleRecordedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SaleRecordedEvent of(Instant occurredAt, Data data) {
        return new SaleRecordedEvent(eventIdFor(data.saleId()), EVENT_TYPE, EVENT_VERSION, occurredAt, AGGREGATE_TYPE,
            data.saleId().toString(), data);
    }

    /** Stable identifier: the same sale always produces the same id. */
    public static UUID eventIdFor(UUID saleId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + saleId).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the company, to preserve the order of its sales. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "SaleRecordedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
