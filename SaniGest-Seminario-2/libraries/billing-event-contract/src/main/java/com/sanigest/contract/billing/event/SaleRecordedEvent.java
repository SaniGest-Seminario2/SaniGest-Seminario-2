package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Venta registrada: una factura que pasa a emitida (al crearla o desde un borrador). Billing Service la publica siempre,
 * para analítica (Analytics Service); una factura emitida es inmutable, así que una venta produce un único evento.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con la empresa como clave de partición: el consumidor recibe en orden las
 * ventas de cada empresa. El {@code eventId} se deriva de la factura ({@link #eventIdFor}) y el consumidor deduplica
 * por {@code eventId}.
 *
 * <p>Sin datos personales: el cliente va solo por id (nada de nombre, RNC ni correo). Fechas en ISO-8601
 * ({@code yyyy-MM-dd}) e importes como texto decimal con dos decimales; cantidades y precios unitarios, como texto
 * decimal sin redondear.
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

    /** Comprobante fiscal: B02, B01, B14 y B15, o sus equivalentes electrónicos. */
    public enum ReceiptType { CONSUMIDOR_FINAL, CREDITO_FISCAL, REGIMEN_ESPECIAL, GUBERNAMENTAL }

    public enum ItemType { PRODUCT, SERVICE }

    /**
     * @param dueDate    {@code null} en las ventas de contado
     * @param createdBy  usuario que registró la factura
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
        List<Line> lines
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
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("Una venta tiene al menos una línea");
            }
        }

        @Override
        public String toString() {
            return "Data[saleId=" + saleId + ", companyId=" + companyId + ", lines=" + lines.size() + "]";
        }
    }

    /** Línea tal como quedó en la factura: nombre del artículo al momento de la venta e importes ya calculados. */
    public record Line(
        UUID productId,
        String productName,
        ItemType itemType,
        String quantity,
        String unitPrice,
        String subtotal,
        String discount,
        String itbis,
        String total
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

    /** Identificador estable: la misma venta siempre produce el mismo id. */
    public static UUID eventIdFor(UUID saleId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + saleId).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: la empresa, para conservar el orden de sus ventas. */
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
