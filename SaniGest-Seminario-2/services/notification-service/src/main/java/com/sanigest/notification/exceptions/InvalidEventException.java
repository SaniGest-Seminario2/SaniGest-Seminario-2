package com.sanigest.notification.exceptions;

import java.time.Instant;
import java.util.UUID;

/**
 * Message that does not meet the contract: permanent error. The message and the code never include the event's
 * values, only the field's name (e.g. {@code INVALID_FIELD:data.recipientEmail}).
 * <p>
 * It is <b>identifiable</b> ({@link #identified()} not null) when the envelope and all the fields have a valid
 * type and the fingerprint could be calculated, but a semantic rule fails (OWNER role, nonce of the wrong
 * length, etc.): it is recorded in the Inbox as REJECTED. Otherwise, it only goes to quarantine, with
 * {@link #eventId()} when it could be read.
 */
public class InvalidEventException extends RuntimeException {

    /** Data of the rejected identifiable event. */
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
