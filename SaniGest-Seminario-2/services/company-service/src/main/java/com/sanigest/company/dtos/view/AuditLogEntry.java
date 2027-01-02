package com.sanigest.company.dtos.view;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Line of the audit log: something done to a document, or to the company itself.
 *
 * @param actorUserId    {@code null} when the system did it
 * @param actorName      {@code null} if User Service did not answer
 * @param targetUserId   member that an action on the company was about; {@code null} on a document
 * @param omittedChanges how many changes did not fit
 */
public record AuditLogEntry(UUID id, Instant occurredAt, UUID actorUserId, String actorName, String action,
    String documentType, String documentId, String documentNumber, UUID targetUserId, String targetName, String reason,
    List<Change> changes, int omittedChanges) {

    /** Both values {@code null}: it changed and its value is not told. */
    public record Change(String field, String before, String after) {}

    public AuditLogEntry withNames(String actor, String target) {
        return new AuditLogEntry(id, occurredAt, actorUserId, actor, action, documentType, documentId, documentNumber,
            targetUserId, target, reason, changes, omittedChanges);
    }

    /** Without names, reasons or values: they may be personal data. */
    @Override
    public String toString() {
        return "AuditLogEntry[id=" + id + ", action=" + action + ", documentType=" + documentType + "]";
    }
}
