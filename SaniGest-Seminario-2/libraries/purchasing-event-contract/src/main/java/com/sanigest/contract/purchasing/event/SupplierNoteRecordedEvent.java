package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Nota de crédito o débito de un proveedor sobre un documento registrado: lo que baja o sube su costo. Va por el mismo topic
 * que {@link PurchaseRecordedEvent}, con la misma clave de partición. Lleva el tipo y la categoría del documento: el
 * consumidor no necesita que la compra haya llegado. Deduplica por {@code eventId}.
 *
 * <p>Sin datos del proveedor. Importes positivos, como texto decimal con dos decimales: el sentido lo da {@code kind}.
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

    /** {@code CREDIT} baja el costo del documento; {@code DEBIT} lo sube. */
    public enum Kind { CREDIT, DEBIT }

    /**
     * @param net             importe sin ITBIS
     * @param expenseCategory categoría del gasto; {@code null} fuera de {@code EXPENSE}
     * @param extraCost       selectivo, otros impuestos y propina de la nota, y la parte de su ITBIS que la factura había
     *                        llevado al costo; {@code null} en los eventos anteriores, que equivale a cero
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
        String extraCost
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
                throw new IllegalArgumentException("companyId debe ser positivo");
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

    /** Clave de partición: la empresa, como sus compras. */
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
