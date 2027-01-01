package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Recorded supplier payment ({@code PAG-000001}). Purchasing Service publishes it so that Billing Service shows it as an
 * expense in "Ingresos y egresos". A payment is immutable, so it produces a single event.
 *
 * <p>A purchase recorded as cash ({@code CMP-000001}) is also published here: it is an expense without a separate
 * payment. In that case {@code paymentId} is the purchase's id ({@link Data#ofCashPurchase()}).
 *
 * <p>The money moved by a supplier note ({@code NPR-000001}) goes the same way, with {@link #NOTE_EVENT_TYPE} and
 * {@link Data#noteKind}: {@code paymentId} is the note's id.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key. The {@code eventId} is derived
 * from the payment ({@link #eventIdFor}) and the consumer deduplicates by {@code paymentId}.
 *
 * <p><b>Sensitive</b>: it carries the supplier's and the author's names, the bank reference and the notes. The topic has
 * short retention and {@link #toString()} does not include them. Dates {@code yyyy-MM-dd} and amount as text with 2
 * decimals.
 */
public record SupplierPaymentRegisteredEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "purchasing.supplier-payment.registered";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "SUPPLIER_PAYMENT";
    public static final String CASH_PURCHASE_AGGREGATE_TYPE = "CASH_PURCHASE";
    public static final String DEFAULT_TOPIC = "purchasing.supplier-payments.v1";

    /**
     * Money moved by a supplier note: same envelope and topic, another type. That way a consumer that does not know it sets
     * it aside instead of counting a refund as a payment.
     */
    public static final String NOTE_EVENT_TYPE = "purchasing.supplier-note.settled";
    public static final String NOTE_AGGREGATE_TYPE = "SUPPLIER_NOTE";

    public enum Method { CASH, TRANSFER, CARD, CHECK }

    public enum NoteKind { CREDIT, DEBIT }

    /**
     * @param purchaseType    type of the document paid
     * @param concept         concept of the document (expense or first line); may be empty
     * @param expenseCategory name of the expense category; {@code null} outside {@code EXPENSE}
     * @param assetCategory   name of the asset category; {@code null} outside {@code ASSET}
     * @param amount          money that left the account (or came in, see {@code noteKind}), already without what was withheld
     * @param reference       required with {@code TRANSFER} and {@code CHECK}
     * @param createdByName   author's display name when recording; {@code null} in a cash purchase
     * @param method          {@code null} only in a cash purchase that did not record it
     * @param accountId       Billing Service money account it came out of, unchecked; {@code null} if it was not
     *                        recorded
     * @param createdAt       instant of the recording (not of the publication)
     * @param noteKind        supplier note that moved the money; {@code null} in payments and cash purchases. With
     *                        {@code CREDIT} the money <b>comes in</b>
     * @param isrWithheld     income tax withheld from the supplier. This one and the next are {@code null} in earlier events,
     *                        which means unknown
     * @param itbisWithheld   ITBIS withheld from the supplier
     * @param gross           what the debt goes down: {@code amount} plus what was withheld
     */
    public record Data(
        UUID paymentId,
        long companyId,
        String number,
        UUID purchaseId,
        String purchaseNumber,
        PurchaseRecordedEvent.Type purchaseType,
        String concept,
        String expenseCategory,
        String assetCategory,
        String supplierName,
        String paymentDate,
        Method method,
        String amount,
        String reference,
        String notes,
        String createdByName,
        Instant createdAt,
        UUID accountId,
        NoteKind noteKind,
        String isrWithheld,
        String itbisWithheld,
        String gross
    ) {
        public Data {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(purchaseId, "purchaseId");
            Objects.requireNonNull(purchaseNumber, "purchaseNumber");
            Objects.requireNonNull(purchaseType, "purchaseType");
            Objects.requireNonNull(supplierName, "supplierName");
            Objects.requireNonNull(paymentDate, "paymentDate");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(createdAt, "createdAt");
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
            if (!paymentId.equals(purchaseId)) {
                Objects.requireNonNull(method, "method");
                Objects.requireNonNull(createdByName, "createdByName");
            }
        }

        /** Purchase recorded as cash, not a payment on credit. */
        public boolean ofCashPurchase() {
            return paymentId.equals(purchaseId);
        }

        @Override
        public String toString() {
            return "Data[paymentId=" + paymentId + ", companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
        }
    }

    public SupplierPaymentRegisteredEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SupplierPaymentRegisteredEvent of(Instant occurredAt, Data data) {
        boolean note = data.noteKind() != null;
        return new SupplierPaymentRegisteredEvent(eventIdFor(data.paymentId()), note ? NOTE_EVENT_TYPE : EVENT_TYPE,
            EVENT_VERSION, occurredAt, note ? NOTE_AGGREGATE_TYPE
                : data.ofCashPurchase() ? CASH_PURCHASE_AGGREGATE_TYPE : AGGREGATE_TYPE, data.paymentId().toString(), data);
    }

    /** Stable identifier: the same payment always produces the same id. */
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
        return "SupplierPaymentRegisteredEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
