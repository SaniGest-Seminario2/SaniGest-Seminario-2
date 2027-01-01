package com.sanigest.contract.audit.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Something that a person, or the system, did to a business document: who, when, and what changed. Every service writes it in
 * the transaction that makes the change, and Company Service stores it for the company's audit log.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key, so what happened to a document arrives
 * in order. The same document can be edited many times, so the {@code eventId} is random: the outbox saves it once and the
 * consumer deduplicates by it.
 *
 * <p>Privacy: never passwords, tokens or full bank data. {@link DocumentSnapshot} hides or masks what should not travel.
 */
public record DocumentAuditedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "audit.document.recorded";
    public static final int EVENT_VERSION = 1;
    public static final String DEFAULT_TOPIC = "audit.events.v1";

    public static final int MAX_CHANGES = 50;
    public static final int MAX_TEXT = 500;
    public static final int MAX_DOCUMENT_ID = 64;
    public static final int MAX_DOCUMENT_NUMBER = 60;

    public enum Action {
        CREATED, UPDATED, DELETED, ISSUED, CREDITED, PAID, VOIDED, APPROVED, REJECTED, AUTHORIZED, EXPORTED
    }

    public enum DocumentType {
        SALES_INVOICE, QUOTE, CREDIT_NOTE, CUSTOMER_PAYMENT, RECURRING_INVOICE, MONEY_MOVEMENT, MONEY_ACCOUNT, PURCHASE,
        SUPPLIER_NOTE, SUPPLIER_PAYMENT, CUSTOMER, SUPPLIER, PRODUCT, STOCK_ADJUSTMENT, STOCK_TRANSFER, WAREHOUSE
    }

    /**
     * Value of a field before and after, as text: amounts in decimal, dates {@code yyyy-MM-dd}, codes by their name. Both
     * {@code null} means that it changed and its value is not told.
     *
     * @param field stable code of the field ({@code creditLimit}), never a label
     */
    public record Change(String field, String before, String after) {
        public Change {
            Objects.requireNonNull(field, "field");
            before = truncate(before);
            after = truncate(after);
        }

        /** Without the values: they may be personal data. */
        @Override
        public String toString() {
            return "Change[field=" + field + "]";
        }
    }

    /**
     * @param actorUserId    {@code null} when the system did it
     * @param documentNumber what people call the document ({@code FAC-000012}, or the name of a customer), at most
     *                       {@value #MAX_DOCUMENT_NUMBER} characters; {@code null} if it has none
     * @param reason         what the person wrote, when the operation asks for it
     * @param changes        at most {@value #MAX_CHANGES}; empty if the action says it all
     * @param omittedChanges how many more there were
     */
    public record Data(
        long companyId,
        UUID actorUserId,
        Action action,
        DocumentType documentType,
        String documentId,
        String documentNumber,
        String reason,
        List<Change> changes,
        int omittedChanges
    ) {
        public Data {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(documentType, "documentType");
            Objects.requireNonNull(documentId, "documentId");
            if (companyId <= 0) throw new IllegalArgumentException("companyId must be positive");
            if (documentId.isBlank() || documentId.length() > MAX_DOCUMENT_ID) {
                throw new IllegalArgumentException("documentId is not valid");
            }
            if (omittedChanges < 0) throw new IllegalArgumentException("omittedChanges cannot be negative");
            documentNumber = truncate(documentNumber, MAX_DOCUMENT_NUMBER);
            reason = truncate(reason);
            changes = changes == null ? List.of() : List.copyOf(changes);
            if (changes.size() > MAX_CHANGES) {
                omittedChanges += changes.size() - MAX_CHANGES;
                changes = changes.subList(0, MAX_CHANGES);
            }
        }

        public Data(long companyId, UUID actorUserId, Action action, DocumentType documentType, String documentId,
                String documentNumber, String reason, List<Change> changes) {
            this(companyId, actorUserId, action, documentType, documentId, documentNumber, reason, changes, 0);
        }

        /** Without the reason or the values: they may be personal data. */
        @Override
        public String toString() {
            return "Data[companyId=" + companyId + ", action=" + action + ", documentType=" + documentType + ", documentId="
                + documentId + "]";
        }
    }

    public DocumentAuditedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static DocumentAuditedEvent of(Instant occurredAt, Data data) {
        return new DocumentAuditedEvent(UUID.randomUUID(), EVENT_TYPE, EVENT_VERSION, occurredAt.truncatedTo(ChronoUnit.MICROS),
            data.documentType().name(), data.documentId(), data);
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
        return "DocumentAuditedEvent[eventId=" + eventId + ", data=" + data + "]";
    }

    private static String truncate(String text) {
        return truncate(text, MAX_TEXT);
    }

    private static String truncate(String text, int maxLength) {
        return text == null || text.length() <= maxLength ? text : text.substring(0, maxLength - 1) + "…";
    }
}
