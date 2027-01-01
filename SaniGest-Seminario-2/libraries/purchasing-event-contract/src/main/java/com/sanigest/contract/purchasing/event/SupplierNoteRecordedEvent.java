package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A supplier's credit or debit note on a recorded document: what lowers or raises its cost. It goes through the same topic
 * as {@link PurchaseRecordedEvent}, with the same partition key. It carries the document's type and category: the consumer
 * does not need the purchase to have arrived. It deduplicates by {@code eventId}.
 *
 * <p>No supplier data. Positive amounts, as decimal text with two decimals: {@code kind} gives the direction.
 */
public record SupplierNoteRecordedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "purchasing.supplier-note.recorded";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;

    /** {@code CREDIT} lowers the document's cost; {@code DEBIT} raises it. */
    public enum Kind { CREDIT, DEBIT }

    /**
     * @param net             amount without ITBIS
     * @param expenseCategory expense category; {@code null} outside {@code EXPENSE}
     * @param extraCost the note's selective tax, other taxes and tip, and the part of its ITBIS that the invoice had
     *                        taken to cost; {@code null} in earlier events, which means zero
     * @param itbisDeductible the note's ITBIS without the part the invoice had taken to cost; {@code null} in earlier events,
     *                        which means unknown
     * @param goodsReturned   whether goods went back to the supplier; {@code false} if only the price changes and {@code null}
     *                        in earlier events, which means unknown
     * @param assetCategory   asset category; {@code null} outside {@code ASSET} and in earlier events
     */
    public record Data(
        UUID noteId,
        UUID purchaseId,
        long companyId,
        String number,
        Kind kind,
        String noteDate,
        PurchaseRecordedEvent.Type purchaseType,
        String expenseCategory,
        String net,
        String itbis,
        String total,
        String extraCost,
        String itbisDeductible,
        Boolean goodsReturned,
        String assetCategory
    ) {
        public Data {
            Objects.requireNonNull(noteId, "noteId");
            Objects.requireNonNull(purchaseId, "purchaseId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(noteDate, "noteDate");
            Objects.requireNonNull(purchaseType, "purchaseType");
            Objects.requireNonNull(net, "net");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
        }
    }

    public SupplierNoteRecordedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SupplierNoteRecordedEvent of(Instant occurredAt, Data data) {
        return new SupplierNoteRecordedEvent(
            UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + data.noteId()).getBytes(StandardCharsets.UTF_8)), EVENT_TYPE,
            EVENT_VERSION, occurredAt, PurchaseRecordedEvent.AGGREGATE_TYPE, data.purchaseId().toString(), data);
    }

    /** Partition key: the company, like its purchases. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "SupplierNoteRecordedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
