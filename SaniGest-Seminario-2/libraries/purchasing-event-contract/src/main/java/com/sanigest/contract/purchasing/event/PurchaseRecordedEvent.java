package com.sanigest.contract.purchasing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Compra registrada: un documento de compras (compra, gasto o activo) que pasa a registrado, al crearlo o desde un
 * borrador. Purchasing Service lo publica siempre, para analítica (Analytics Service); un registro es inmutable, así
 * que cada documento produce un único evento.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con la empresa como clave de partición. El {@code eventId} se deriva del
 * documento ({@link #eventIdFor}) y el consumidor deduplica por {@code eventId}.
 *
 * <p>Un gasto ({@link Type#EXPENSE}) no tiene líneas: su importe está en los totales y lleva {@code expenseCategory}.
 * Un activo lleva {@code assetCategory}. Fechas en ISO-8601 ({@code yyyy-MM-dd}) e importes como texto decimal con dos
 * decimales; cantidades y costos unitarios, como texto decimal sin redondear.
 */
public record PurchaseRecordedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "purchasing.purchase.recorded";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "PURCHASE";
    public static final String DEFAULT_TOPIC = "purchasing.purchases.v1";

    public enum Type { PURCHASE, EXPENSE, ASSET }

    public enum PaymentCondition { CASH, CREDIT }

    /** Recepción de la mercancía; solo informativa fuera de {@link Type#PURCHASE}. */
    public enum ReceptionStatus { PENDING, PARTIAL, COMPLETE }

    /**
     * @param dueDate          {@code null} en las compras de contado
     * @param receptionStatus  {@code null} si el documento no la registra
     * @param expenseCategory  nombre de la categoría del gasto; {@code null} fuera de {@link Type#EXPENSE}
     * @param assetCategory    nombre de la categoría del activo; {@code null} fuera de {@link Type#ASSET}
     * @param createdBy        usuario que registró el documento
     * @param extraCost        lo que cuesta además del importe sin ITBIS (selectivo, otras tasas, propina legal e ITBIS
     *                         llevado al costo); {@code null} en los eventos anteriores, que equivale a cero
     */
    public record Data(
        UUID purchaseId,
        long companyId,
        String number,
        Type type,
        String documentDate,
        String dueDate,
        PaymentCondition paymentCondition,
        ReceptionStatus receptionStatus,
        UUID supplierId,
        String expenseCategory,
        String assetCategory,
        UUID createdBy,
        String subtotal,
        String discount,
        String itbis,
        String total,
        List<Line> lines,
        String extraCost
    ) {
        public Data {
            Objects.requireNonNull(purchaseId, "purchaseId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(documentDate, "documentDate");
            Objects.requireNonNull(paymentCondition, "paymentCondition");
            Objects.requireNonNull(supplierId, "supplierId");
            Objects.requireNonNull(createdBy, "createdBy");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
        }

        @Override
        public String toString() {
            return "Data[purchaseId=" + purchaseId + ", companyId=" + companyId + ", type=" + type + "]";
        }
    }

    /**
     * @param productId   producto del catálogo; {@code null} en las líneas descriptivas (activos)
     * @param productName nombre del producto al registrar; {@code null} si no hay producto
     * @param description descripción libre de la línea; {@code null} si no tiene
     */
    public record Line(
        UUID productId,
        String productName,
        String description,
        String quantity,
        String unitCost,
        String subtotal,
        String discount,
        String itbis,
        String total
    ) {
        public Line {
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(unitCost, "unitCost");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
        }
    }

    public PurchaseRecordedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static PurchaseRecordedEvent of(Instant occurredAt, Data data) {
        return new PurchaseRecordedEvent(eventIdFor(data.purchaseId()), EVENT_TYPE, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.purchaseId().toString(), data);
    }

    /** Identificador estable: el mismo documento siempre produce el mismo id. */
    public static UUID eventIdFor(UUID purchaseId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + purchaseId).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: la empresa, para conservar el orden de sus compras. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "PurchaseRecordedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
