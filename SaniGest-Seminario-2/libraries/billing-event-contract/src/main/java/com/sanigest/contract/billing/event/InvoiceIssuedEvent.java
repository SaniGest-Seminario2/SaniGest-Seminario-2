package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Issued invoice that must be sent to the customer by email. Billing Service only publishes it if the company turned on
 * "Enviar factura por correo al emitir" and the customer has an email address; Notification Service turns it into an
 * email with the invoice summary.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the invoice's id as the partition key. The {@code eventId} is
 * derived from the invoice ({@link #eventIdFor}): an invoice produces at most one event and the consumer deduplicates by
 * {@code eventId}.
 *
 * <p>It carries a snapshot of what the email shows (names, amounts, recipient), taken when issuing: the email does not
 * change if the customer or the company change later. It contains personal data: it is not logged.
 * Dates in ISO-8601 ({@code yyyy-MM-dd}) and amounts as decimal text with two decimals.
 */
public record InvoiceIssuedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.invoice.issued";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "SALES_INVOICE";
    public static final String DEFAULT_TOPIC = "billing.invoice-notifications.v1";

    /** Payment terms, as the invoice stores them. */
    public enum PaymentCondition { CASH, CREDIT }

    /**
     * @param ncf            fiscal receipt; {@code null} if the receipt type has none
     * @param dueDate        {@code null} in cash invoices
     * @param companyEmail   the company's contact email; {@code null} if it has none
     * @param invoiceFooter  configured invoice footer; {@code null} if there is none
     * @param companyTaxId   the company's RNC or national ID; {@code null} in events from before it was sent
     * @param electronic     DGII seal; {@code null} if the invoice is not electronic
     * @param addedTaxes     legal tip, selective tax and other taxes, within {@code total}; {@code null} if it has none
     * @param language       the one to write to the customer in ({@code en-US}); {@code null} in the events from before it: Spanish
     */
    public record Data(
        UUID invoiceId,
        long companyId,
        String number,
        String ncf,
        String issueDate,
        String dueDate,
        PaymentCondition paymentCondition,
        String subtotal,
        String discount,
        String itbis,
        String total,
        String customerName,
        String recipientEmail,
        String companyName,
        String companyEmail,
        String invoiceFooter,
        String companyTaxId,
        Electronic electronic,
        String addedTaxes,
        String language
    ) {
        public Data {
            Objects.requireNonNull(invoiceId, "invoiceId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(issueDate, "issueDate");
            Objects.requireNonNull(paymentCondition, "paymentCondition");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            Objects.requireNonNull(customerName, "customerName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(companyName, "companyName");
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
        }

        /** No names, emails or amounts. */
        @Override
        public String toString() {
            return "Data[invoiceId=" + invoiceId + ", companyId=" + companyId + "]";
        }
    }

    /**
     * Seal of an accepted electronic invoice, to verify it with the DGII.
     *
     * @param simulated issued with the simulated DGII: no fiscal validity
     */
    public record Electronic(String securityCode, String qrUrl, Instant signedAt, boolean simulated) {}

    public InvoiceIssuedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static InvoiceIssuedEvent of(Instant occurredAt, Data data) {
        return new InvoiceIssuedEvent(eventIdFor(data.invoiceId()), EVENT_TYPE, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.invoiceId().toString(), data);
    }

    /** Stable identifier: the same invoice always produces the same id. */
    public static UUID eventIdFor(UUID invoiceId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + invoiceId).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the invoice. */
    public String partitionKey() {
        return aggregateId;
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** No personal data. */
    @Override
    public String toString() {
        return "InvoiceIssuedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
