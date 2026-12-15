package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * La invitación llegó a un estado terminal (revocada, aceptada o rechazada): ningún correo pendiente de entrega para
 * ella sigue siendo útil.
 *
 * <p>Se publica por el mismo topic que {@link CompanyInvitationCreatedEvent} y con la misma clave de partición
 * (invitationId). El cierre es definitivo, porque una invitación terminal nunca vuelve a PENDING y reincorporarse exige
 * una invitación nueva con otro id. Por eso el consumidor puede aplicarlo en cualquier orden respecto de los eventos de
 * entrega: uno que llegue después del cierre nace cancelado.
 *
 * <p>No lleva correo, token ni material cifrado.
 */
public record CompanyInvitationClosedEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.invitation.closed";
    public static final int EVENT_VERSION = 1;
    public static final String LOGICAL_NAME = EVENT_TYPE + ".v" + EVENT_VERSION;

    /** Motivo del cierre. Un valor desconocido para el consumidor se trata como mensaje inválido (cuarentena). */
    public enum Reason { REVOKED, ACCEPTED, DECLINED }

    public record Data(UUID invitationId, long companyId, Reason reason) {
        public Data {
            Objects.requireNonNull(invitationId, "invitationId");
            Objects.requireNonNull(reason, "reason");
        }
    }

    public CompanyInvitationClosedEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static CompanyInvitationClosedEvent of(UUID eventId, Instant occurredAt, Data data) {
        return new CompanyInvitationClosedEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt,
            CompanyInvitationCreatedEvent.AGGREGATE_TYPE, data.invitationId().toString(), data);
    }

    @Override
    public String id() {
        return eventId.toString();
    }
}
