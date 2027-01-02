package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Payment reminder that a user sends to a customer by email. Billing Service publishes it to {@value #DEFAULT_TOPIC} with
 * the receivable's id as the partition key. The {@code eventId} is derived from the receivable and the day
 * ({@link #eventIdFor}): a receivable produces at most one reminder per day.
 *
 * <p>It is a snapshot of the balances when it is sent. It contains personal data: it is not logged. Dates in ISO-8601
 * ({@code yyyy-MM-dd}) and amounts as decimal text with two decimals.
 */
public record CollectionReminderEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.collection.reminder";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "RECEIVABLE";
    public static final String DEFAULT_TOPIC = "billing.collection-reminders.v1";
    /** More receivables do not fit in a readable email. */
    public static final int MAX_DOCUMENTS = 25;

    /** A receivable. @param number that of the invoice or, for an opening balance, the one it came with */
    public record Document(String number, String dueDate, String balance) {
        public Document {
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(dueDate, "dueDate");
            Objects.requireNonNull(balance, "balance");
        }
    }

    /**
     * @param invoiceId    the receivable it was sent from; it is always in {@code documents}
     * @param sentOn       business date it was sent: decides which receivables are overdue
     * @param companyEmail the company's contact email; {@code null} if it has none
     * @param companyTaxId the company's RNC or national ID; {@code null} if unknown
     * @param documents    between 1 and {@value #MAX_DOCUMENTS}, by due date
     * @param total        sum of the balances in {@code documents}
     * @param language     the one to write to the customer in ({@code en-US}); {@code null} in the events from before it: Spanish
     */
    public record Data(
        UUID invoiceId,
        long companyId,
        String sentOn,
        String customerName,
        String recipientEmail,
        String companyName,
        String companyEmail,
        String companyTaxId,
        List<Document> documents,
        String total,
        String language
    ) {
        public Data {
            Objects.requireNonNull(invoiceId, "invoiceId");
            Objects.requireNonNull(sentOn, "sentOn");
            Objects.requireNonNull(customerName, "customerName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(total, "total");
            documents = List.copyOf(documents);
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
            if (documents.isEmpty() || documents.size() > MAX_DOCUMENTS) {
                throw new IllegalArgumentException("documents must have between 1 and " + MAX_DOCUMENTS);
            }
        }

        /** No names, emails or amounts. */
        @Override
        public String toString() {
            return "Data[invoiceId=" + invoiceId + ", companyId=" + companyId + "]";
        }
    }

    public CollectionReminderEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static CollectionReminderEvent of(Instant occurredAt, Data data) {
        return new CollectionReminderEvent(eventIdFor(data.invoiceId(), data.sentOn()), EVENT_TYPE, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.invoiceId().toString(), data);
    }

    /** Stable identifier: the same receivable on the same day always produces the same id. */
    public static UUID eventIdFor(UUID invoiceId, String sentOn) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + invoiceId + ":" + sentOn).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the receivable. */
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
        return "CollectionReminderEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
