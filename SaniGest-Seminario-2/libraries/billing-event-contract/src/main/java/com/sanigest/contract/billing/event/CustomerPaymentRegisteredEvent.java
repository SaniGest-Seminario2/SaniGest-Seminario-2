package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Recorded collection of an invoice on credit or of an opening balance ({@code REC-000001}). Billing Service publishes it
 * for accounting. A collection is immutable, so it produces a single event.
 *
 * <p>A cash sale does not go through here: {@link SaleRecordedEvent} says which account received it.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key. The {@code eventId} is derived
 * from the collection ({@link #eventIdFor}) and the consumer deduplicates by {@code eventId}.
 *
 * <p>No personal data: the customer and the author go only by id, and neither the bank reference nor the notes go. Dates
 * {@code yyyy-MM-dd} and amounts as decimal text with two decimals.
 */
public record CustomerPaymentRegisteredEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.customer-payment.registered";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "CUSTOMER_PAYMENT";
    public static final String DEFAULT_TOPIC = "billing.customer-payments.v1";

    /**
     * @param amount        what the invoice's balance goes down: {@code received + isrWithheld + itbisWithheld}
     * @param isrWithheld   income tax the customer withheld
     * @param itbisWithheld ITBIS the customer withheld
     * @param received      money that came in; {@code 0.00} if everything was withheld
     * @param method        {@code null} only if everything was withheld
     * @param accountId     money account that received it; {@code null} like {@code method}
     * @param createdBy     user who recorded it
     */
    public record Data(
        UUID paymentId,
        long companyId,
        String number,
        UUID invoiceId,
        String invoiceNumber,
        UUID customerId,
        String paymentDate,
        String amount,
        String isrWithheld,
        String itbisWithheld,
        String received,
        SaleRecordedEvent.PaymentMethod method,
        UUID accountId,
        UUID createdBy
    ) {
        public Data {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(invoiceId, "invoiceId");
            Objects.requireNonNull(invoiceNumber, "invoiceNumber");
            Objects.requireNonNull(customerId, "customerId");
            Objects.requireNonNull(paymentDate, "paymentDate");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(isrWithheld, "isrWithheld");
            Objects.requireNonNull(itbisWithheld, "itbisWithheld");
            Objects.requireNonNull(received, "received");
            Objects.requireNonNull(createdBy, "createdBy");
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
        }
    }

    public CustomerPaymentRegisteredEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static CustomerPaymentRegisteredEvent of(Instant occurredAt, Data data) {
        return new CustomerPaymentRegisteredEvent(eventIdFor(data.paymentId()), EVENT_TYPE, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.paymentId().toString(), data);
    }

    /** Stable identifier: the same collection always produces the same id. */
    public static UUID eventIdFor(UUID paymentId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + paymentId).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the company. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "CustomerPaymentRegisteredEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
