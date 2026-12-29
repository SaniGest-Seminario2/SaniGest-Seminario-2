package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Aviso por correo sobre la suscripción de una empresa a SaniGest: vencimientos, pagos y rechazos (docs/subscriptions.md).
 *
 * <p>Se publica en {@value #DEFAULT_TOPIC} con el id de la empresa como clave de partición. Company Service decide cuándo
 * toca cada aviso y lo registra una sola vez; Notification Service solo lo convierte en correo. Lleva un snapshot con
 * datos personales (nombre y correo): no se registra.
 */
public record SubscriptionNoticeEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.subscription.notice";
    public static final int EVENT_VERSION = 1;
    public static final String AGGREGATE_TYPE = "COMPANY_SUBSCRIPTION";
    public static final String DEFAULT_TOPIC = "company.subscription-notifications.v1";

    /** Qué se avisa y qué fecha lleva {@link Data#date}. */
    public enum Kind {
        /** La prueba termina pronto; fecha: su fin. */
        TRIAL_ENDING,
        /** La prueba terminó y empezó la gracia; fecha: fin de la gracia. */
        TRIAL_ENDED,
        /** El periodo pagado termina pronto y no se renovará; fecha: su fin. */
        PLAN_ENDING,
        /** La empresa quedó en solo lectura; fecha: desde cuándo. */
        READ_ONLY,
        /** Cobro aprobado: primer pago, cambio de plan o renovación; fecha: próxima renovación. */
        PAYMENT_APPROVED,
        /** Renovación rechazada; fecha: fin de la gracia. */
        RENEWAL_DECLINED,
        /** Mensaje de la empresa para SaniGest: el destinatario es SaniGest; fecha: cuándo se escribió. */
        SUPPORT_REQUEST
    }

    /**
     * @param plan          {@code BASIC} o {@code PRO}
     * @param amount        texto decimal con dos decimales, en DOP; solo en pagos y rechazos
     * @param card          marca y últimos cuatro dígitos; solo en pagos y rechazos
     * @param declineReason motivo apto para mostrar; solo en rechazos
     * @param message       lo que escribió la empresa, con saltos de línea; solo en {@link Kind#SUPPORT_REQUEST}
     * @param replyTo       correo de quien lo escribió; solo en {@link Kind#SUPPORT_REQUEST}
     * @param language      idioma del correo ({@code es-DO}, {@code en-US}): el de la configuración de la empresa;
     *                      {@code null} en {@link Kind#SUPPORT_REQUEST} y en los eventos anteriores a este campo
     */
    public record Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                       String amount, String card, String declineReason, String message, String replyTo,
                       String language) {
        public Data {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(date, "date");
        }

        /** Sin idioma: el predeterminado de Notification Service. */
        public Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                    String amount, String card, String declineReason, String message, String replyTo) {
            this(companyId, kind, companyName, recipientEmail, plan, date, amount, card, declineReason, message, replyTo, null);
        }

        /** Aviso para la empresa. */
        public Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                    String amount, String card, String declineReason) {
            this(companyId, kind, companyName, recipientEmail, plan, date, amount, card, declineReason, null, null, null);
        }

        /** Sin nombres, correos, importes ni mensajes. */
        @Override
        public String toString() {
            return "Data[companyId=" + companyId + ", kind=" + kind + "]";
        }
    }

    public SubscriptionNoticeEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SubscriptionNoticeEvent of(UUID eventId, Instant occurredAt, Data data) {
        return new SubscriptionNoticeEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, AGGREGATE_TYPE,
            Long.toString(data.companyId()), data);
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Sin datos personales. */
    @Override
    public String toString() {
        return "SubscriptionNoticeEvent[eventId=" + eventId + ", data=" + data + "]";
    }
}
