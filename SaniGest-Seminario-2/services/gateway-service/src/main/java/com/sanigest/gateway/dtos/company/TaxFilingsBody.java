package com.sanigest.gateway.dtos.company;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A month's returns marked as filed (docs/tax-filings.md).
 *
 * @param month   YYYY-MM
 * @param filings the current ones, at most one per form
 * @param events  the month's history, the most recent first
 */
public record TaxFilingsBody(long companyId, String month, List<Event> filings, List<Event> events) {

    /**
     * @param form      {@code 606}, {@code 607}, {@code 608} or {@code IT1}
     * @param action    {@code FILED} or {@code UNDONE}
     * @param filedOn   {@code null} if the mark was removed
     * @param actorName {@code null} if it could not be obtained
     */
    public record Event(
        @AllowedValues({"606", "607", "608", "IT1"}) String form,
        @AllowedValues({"FILED", "UNDONE"}) String action,
        @Nullable String filedOn,
        @Nullable String actorName,
        String occurredAt
    ) {}
}
