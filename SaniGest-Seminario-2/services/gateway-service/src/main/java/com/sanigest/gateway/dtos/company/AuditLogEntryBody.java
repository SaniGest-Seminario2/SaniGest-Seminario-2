package com.sanigest.gateway.dtos.company;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Line of the audit log. {@code actorUserId} null: the system did it. {@code actorName} null with an {@code actorUserId}: the
 * name could not be obtained. {@code targetName}: the member that an action on the company was about.
 */
public record AuditLogEntryBody(String id, String occurredAt, @Nullable String actorUserId, @Nullable String actorName, String action,
    @Nullable String documentType, @Nullable String documentId, @Nullable String documentNumber, @Nullable String targetUserId,
    @Nullable String targetName, @Nullable String reason, List<Change> changes, int omittedChanges) {

    /** {@code field} is a stable code. Both values null: it changed and its value is not told. */
    public record Change(String field, @Nullable String before, @Nullable String after) {}
}
