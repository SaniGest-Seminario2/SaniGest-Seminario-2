package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Recordatorio de cobro que un usuario envía por correo a un cliente. Lo publica Billing Service en
 * {@value #DEFAULT_TOPIC} con el id de la cuenta como clave de partición. El {@code eventId} se deriva de la cuenta y el día
 * ({@link #eventIdFor}): una cuenta produce como máximo un recordatorio al día.
 *
 * <p>Es un snapshot de los saldos al enviarlo. Contiene datos personales: no se registra. Fechas en ISO-8601
 * ({@code yyyy-MM-dd}) e importes como texto decimal con dos decimales.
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
    /** Más cuentas no caben en un correo legible. */
    public static final int MAX_DOCUMENTS = 25;

    /** Una cuenta por cobrar. @param number el de la factura o, en un saldo inicial, el que traía */
    public record Document(String number, String dueDate, String balance) {
        public Document {
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(dueDate, "dueDate");
            Objects.requireNonNull(balance, "balance");
        }
    }

    /**
     * @param invoiceId    la cuenta desde la que se envió; siempre está en {@code documents}
     * @param sentOn       fecha de negocio del envío: decide qué cuentas están vencidas
     * @param companyEmail correo de contacto de la empresa; {@code null} si no tiene
     * @param companyTaxId RNC o cédula de la empresa; {@code null} si no se conoce
     * @param documents    entre 1 y {@value #MAX_DOCUMENTS}, por vencimiento
     * @param total        suma de los saldos de {@code documents}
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
        String total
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
                throw new IllegalArgumentException("companyId debe ser positivo");
            }
            if (documents.isEmpty() || documents.size() > MAX_DOCUMENTS) {
                throw new IllegalArgumentException("documents debe tener entre 1 y " + MAX_DOCUMENTS);
            }
        }

        /** Sin nombres, correos ni importes. */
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

    /** Identificador estable: la misma cuenta el mismo día siempre produce el mismo id. */
    public static UUID eventIdFor(UUID invoiceId, String sentOn) {
        return UUID.nameUUIDFromBytes((LOGICAL_NAME + ":" + invoiceId + ":" + sentOn).getBytes(StandardCharsets.UTF_8));
    }

    /** Clave de partición: la cuenta. */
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
        return "CollectionReminderEvent[eventId=" + eventId + ", aggregateId=" + aggregateId + "]";
    }
}
