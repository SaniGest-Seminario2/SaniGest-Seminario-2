package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Evento {@value #LOGICAL_NAME}: se creó una invitación empresarial que debe entregarse al destinatario.
 * <p>
 * {@code eventId} es estable: se conserva en todos los reintentos de publicación y permite consumidores
 * idempotentes. {@code aggregateId} es el id de la invitación. El token viaja solo cifrado
 * ({@code protectedToken}) y vinculado por AAD a los metadatos de este evento.
 * <p>
 * Formato JSON: fechas ISO-8601 en UTC, UUID como texto, {@code role} como nombre del rol.
 */
public record CompanyInvitationCreatedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data,
    EncryptedInvitationToken protectedToken
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.invitation.created";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;
    public static final String AGGREGATE_TYPE = "COMPANY_INVITATION";

    /**
     * Roles que puede llevar una invitación ({@code data.role}). OWNER nunca se invita. Company Service
     * comprueba en sus pruebas que coincide con sus roles delegables; los consumidores rechazan cualquier otro.
     */
    public static final Set<String> INVITABLE_ROLES =
        Set.of("ADMIN", "BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER");

    /**
     * Datos de negocio necesarios para la notificación. Sin secretos.
     *
     * @param language idioma del correo ({@code es-DO}, {@code en-US}): el de la configuración de la empresa. {@code null}
     *                 en los eventos anteriores a este campo. No forma parte del AAD del token.
     */
    public record Data(
        UUID invitationId,
        long companyId,
        String companyName,
        String recipientEmail,
        String role,
        UUID invitedBy,
        Instant expiresAt,
        String language
    ) {
        public Data {
            Objects.requireNonNull(invitationId, "invitationId");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(role, "role");
            Objects.requireNonNull(invitedBy, "invitedBy");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        /** Sin idioma: el predeterminado de Notification Service. */
        public Data(UUID invitationId, long companyId, String companyName, String recipientEmail, String role,
                    UUID invitedBy, Instant expiresAt) {
            this(invitationId, companyId, companyName, recipientEmail, role, invitedBy, expiresAt, null);
        }

        /** Sin el correo del destinatario. */
        @Override
        public String toString() {
            return "Data[invitationId=" + invitationId + ", companyId=" + companyId + ", role=" + role
                + ", expiresAt=" + expiresAt + "]";
        }
    }

    public CompanyInvitationCreatedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(protectedToken, "protectedToken");
    }

    /** Crea el evento v1 con los metadatos fijos y {@code aggregateId = data.invitationId}. */
    public static CompanyInvitationCreatedEvent of(UUID eventId, Instant occurredAt, Data data,
                                                   EncryptedInvitationToken protectedToken) {
        return new CompanyInvitationCreatedEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, AGGREGATE_TYPE,
            data.invitationId().toString(), data, protectedToken);
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** Sin correo ni material cifrado. */
    @Override
    public String toString() {
        return "CompanyInvitationCreatedEvent[eventId=" + eventId + ", eventType=" + eventType + ", eventVersion="
            + eventVersion + ", aggregateId=" + aggregateId + ", data=" + data + ", protectedToken=" + protectedToken + "]";
    }
}
