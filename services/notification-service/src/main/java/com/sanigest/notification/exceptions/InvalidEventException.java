package com.sanigest.notification.exceptions;

import java.time.Instant;
import java.util.UUID;

/**
 * Mensaje que no cumple el contrato: error permanente. El mensaje y el código nunca incluyen valores del
 * evento, solo el nombre del campo (p. ej. {@code INVALID_FIELD:data.recipientEmail}).
 * <p>
 * Es <b>identificable</b> ({@link #identified()} no nulo) cuando el sobre y todos los campos tienen tipo válido
 * y se pudo calcular el fingerprint, pero falla una regla semántica (rol OWNER, nonce de longitud incorrecta,
 * etc.): se registra en el Inbox como REJECTED. Si no, solo va a cuarentena, con {@link #eventId()} cuando se
 * pudo leer.
 */
public class InvalidEventException extends RuntimeException {

    /** Datos del evento identificable rechazado. */
    public record Identified(UUID eventId, String eventType, int eventVersion, Instant occurredAt,
                             String sourceService, String aggregateType, String aggregateId, String fingerprint) {}

    private final String code;
    private final UUID eventId;
    private final Identified identified;

    public InvalidEventException(String code, UUID eventId) {
        this(code, eventId, null);
    }

    public InvalidEventException(String code, Identified identified) {
        this(code, identified.eventId(), identified);
    }

    private InvalidEventException(String code, UUID eventId, Identified identified) {
        super("Evento inválido: " + code, null, false, false);
        this.code = code;
        this.eventId = eventId;
        this.identified = identified;
    }

    public String code() { return code; }
    public UUID eventId() { return eventId; }
    public Identified identified() { return identified; }
    public String fingerprint() { return identified == null ? null : identified.fingerprint(); }
}
