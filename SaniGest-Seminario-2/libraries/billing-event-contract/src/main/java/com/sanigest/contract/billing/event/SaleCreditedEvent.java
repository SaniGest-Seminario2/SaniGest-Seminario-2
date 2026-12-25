package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Nota de crédito emitida sobre una venta: lo que hay que restarle. Va por el mismo topic que
 * {@link SaleRecordedEvent}, con la misma clave de partición. El consumidor deduplica por {@code eventId} y no debe
 * suponer que la venta ya llegó.
 *
 * <p>Sin datos personales. Importes positivos, como texto decimal con dos decimales; las cantidades, sin redondear.
 */
public record SaleCreditedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "billing.sale.credited";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;

    /** @param saleId la factura acreditada */
    public record Data(
        UUID creditNoteId,
        UUID saleId,
        long companyId,
        String number,
        String creditDate,
        String subtotal,
        String discount,
        String itbis,
        String total,
        List<Line> lines
    ) {
        public Data {
            Objects.requireNonNull(creditNoteId, "creditNoteId");
            Objects.requireNonNull(saleId, "saleId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(creditDate, "creditDate");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
            lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("Una nota de crédito tiene al menos una línea");
            }
        }
    }

    /** @param saleLine posición de la línea en la venta, desde 1 */
    public record Line(int saleLine, String quantity, String subtotal, String discount, String itbis, String total) {
        public Line {
            Objects.requireNonNull(quantity, "quantity");
            Objects.requireNonNull(subtotal, "subtotal");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(itbis, "itbis");
            Objects.requireNonNull(total, "total");
        }
    }

    public SaleCreditedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SaleCreditedEvent of(Instant occurredAt, Data data) {
        return new SaleCreditedEvent(
            UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + data.creditNoteId()).getBytes(StandardCharsets.UTF_8)), EVENT_TYPE,
            EVENT_VERSION, occurredAt, SaleRecordedEvent.AGGREGATE_TYPE, data.saleId().toString(), data);
    }

    /** Clave de partición: la empresa, como sus ventas. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "SaleCreditedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
