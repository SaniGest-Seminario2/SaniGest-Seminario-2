package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Pago a proveedor registrado ({@code PAG-000001}). Purchasing Service lo publica para que Billing Service lo muestre
 * como egreso en "Ingresos y egresos" (docs/movement-api.md). Un pago es inmutable, así que produce un único evento.
 *
 * <p>Una compra registrada de contado ({@code CMP-000001}) también se publica aquí: es un egreso sin pago aparte. En ese
 * caso {@code paymentId} es el id de la compra ({@link Data#ofCashPurchase()}).
 *
 * <p>El dinero que mueve una nota de proveedor ({@code NPR-000001}) va igual, con {@link #NOTE_EVENT_TYPE} y
 * {@link Data#noteKind}: {@code paymentId} es el id de la nota.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con la empresa como clave de partición. El {@code eventId} se deriva del
 * pago ({@link #eventIdFor}) y el consumidor deduplica por {@code paymentId}.
 *
 * <p><b>Sensible</b>: lleva el nombre del proveedor y del autor, la referencia bancaria y las notas. El topic tiene
 * retención corta y {@link #toString()} no los incluye. Fechas {@code yyyy-MM-dd} e importe como texto con 2 decimales.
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
     * Dinero movido por una nota de proveedor: mismo sobre y topic, otro tipo. Así un consumidor que no la conoce la aparta
     * en lugar de contar una devolución como un pago.
     */
    public static final String NOTE_EVENT_TYPE = "purchasing.supplier-note.settled";
    public static final String NOTE_AGGREGATE_TYPE = "SUPPLIER_NOTE";

    public enum Method { CASH, TRANSFER, CARD, CHECK }

    public enum NoteKind { CREDIT, DEBIT }

    /**
     * @param purchaseType    tipo del documento pagado
     * @param concept         concepto del documento (gasto o primera línea); puede estar vacío
     * @param expenseCategory nombre de la categoría del gasto; {@code null} fuera de {@code EXPENSE}
     * @param assetCategory   nombre de la categoría del activo; {@code null} fuera de {@code ASSET}
     * @param reference       obligatoria con {@code TRANSFER} y {@code CHECK}
     * @param createdByName   nombre visible del autor al registrar; {@code null} en una compra de contado
     * @param method          {@code null} solo en una compra de contado que no lo registró
     * @param accountId       cuenta de dinero de Billing Service de la que salió, sin comprobar; {@code null} si no se
     *                        registró
     * @param createdAt       instante del registro (no el de publicación)
     * @param noteKind        nota de proveedor que movió el dinero; {@code null} en los pagos y las compras de contado. Con
     *                        {@code CREDIT} el dinero <b>entra</b>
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
        NoteKind noteKind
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
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
            if (!paymentId.equals(purchaseId)) {
                Objects.requireNonNull(method, "method");
                Objects.requireNonNull(createdByName, "createdByName");
            }
        }

        /** Compra registrada de contado, no un pago a crédito. */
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

    /** Identificador estable: el mismo pago siempre produce el mismo id. */
    public static UUID eventIdFor(UUID paymentId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + paymentId).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: la empresa. */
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
