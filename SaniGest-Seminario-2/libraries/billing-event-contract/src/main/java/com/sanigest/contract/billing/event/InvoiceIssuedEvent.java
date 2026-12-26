package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Factura emitida que debe enviarse por correo al cliente. Billing Service solo lo publica si la empresa activó
 * "Enviar factura por correo al emitir" y el cliente tiene correo; Notification Service lo convierte en un correo con
 * el resumen de la factura.
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con el id de la factura como clave de partición. El {@code eventId} se deriva
 * de la factura ({@link #eventIdFor}): una factura produce como máximo un evento y el consumidor deduplica por
 * {@code eventId}.
 *
 * <p>Lleva un snapshot de lo que muestra el correo (nombres, importes, destinatario), tomado al emitir: el correo no
 * cambia si después cambian el cliente o la empresa. Contiene datos personales: no se registra.
 * Fechas en ISO-8601 ({@code yyyy-MM-dd}) e importes como texto decimal con dos decimales.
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

    /** Condición de pago, tal como la guarda la factura. */
    public enum PaymentCondition { CASH, CREDIT }

    /**
     * @param ncf            comprobante fiscal; {@code null} si el tipo de comprobante no lleva
     * @param dueDate        {@code null} en las facturas de contado
     * @param companyEmail   correo de contacto de la empresa; {@code null} si no tiene
     * @param invoiceFooter  pie de factura configurado; {@code null} si no hay
     * @param companyTaxId   RNC o cédula de la empresa; {@code null} en los eventos anteriores a que se enviara
     * @param electronic     sello de la DGII; {@code null} si la factura no es electrónica
     * @param addedTaxes     propina legal, selectivo y otros impuestos, dentro de {@code total}; {@code null} si no tiene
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
        String addedTaxes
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
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
        }

        /** Sin nombres, correos ni importes. */
        @Override
        public String toString() {
            return "Data[invoiceId=" + invoiceId + ", companyId=" + companyId + "]";
        }
    }

    /**
     * Sello de una factura electrónica aceptada, para verificarla en la DGII.
     *
     * @param simulated emitida con la DGII simulada: sin validez fiscal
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

    /** Identificador estable: la misma factura siempre produce el mismo id. */
    public static UUID eventIdFor(UUID invoiceId) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + invoiceId).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: la factura. */
    public String partitionKey() {
        return aggregateId;
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Sin datos personales. */
    @Override
    public String toString() {
        return "InvoiceIssuedEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
