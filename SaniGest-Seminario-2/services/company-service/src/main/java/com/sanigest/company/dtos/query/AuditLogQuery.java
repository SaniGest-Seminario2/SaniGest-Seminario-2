package com.sanigest.company.dtos.query;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Filters of the audit log; {@code null} = all.
 *
 * @param from         first day, in the company's time zone
 * @param to           last day, included
 * @param documentType type of document, or of what an action on the company was about ({@code MEMBERSHIP})
 * @param action       action on a document or on the company ({@code MEMBER_SUSPENDED})
 */
public record AuditLogQuery(PageQuery page, LocalDate from, LocalDate to, UUID actorUserId, String documentType,
    String documentId, String action) {

    public static final int DEFAULT_SIZE = 50;
}
