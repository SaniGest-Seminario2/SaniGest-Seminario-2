package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Month close (docs/month-close.md).
 *
 * @param closedThrough     last closed day; {@code null} if nothing is closed
 * @param lastClosableMonth YYYY-MM: the last finished month
 * @param events            the most recent first
 */
public record MonthClosingBody(long companyId, String closedThrough, String lastClosableMonth, List<Event> events) {

    /**
     * @param action    {@code CLOSED} or {@code REOPENED}
     * @param reason    {@code null} in a close
     * @param actorName {@code null} if it could not be obtained
     */
    public record Event(String action, String month, String reason, String actorName, String occurredAt) {}
}
