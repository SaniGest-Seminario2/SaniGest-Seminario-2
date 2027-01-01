package com.sanigest.gateway.dtos.company;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Month close (docs/month-close.md).
 *
 * @param closedThrough     last closed day; {@code null} if nothing is closed
 * @param lastClosableMonth YYYY-MM: the last finished month
 * @param events            the most recent first
 */
public record MonthClosingBody(
    long companyId,
    @Nullable String closedThrough,
    String lastClosableMonth,
    List<Event> events
) {

    /**
     * @param action    {@code CLOSED} or {@code REOPENED}
     * @param reason    {@code null} in a close
     * @param actorName {@code null} if it could not be obtained
     */
    public record Event(
        @AllowedValues({"CLOSED", "REOPENED"}) String action,
        String month,
        @Nullable String reason,
        @Nullable String actorName,
        String occurredAt
    ) {}
}
