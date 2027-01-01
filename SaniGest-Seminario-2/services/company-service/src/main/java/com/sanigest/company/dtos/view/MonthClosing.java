package com.sanigest.company.dtos.view;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * The company's month close.
 *
 * @param closedThrough     last closed day; {@code null} if there is none
 * @param lastClosableMonth the last finished month
 * @param events            the most recent first
 */
public record MonthClosing(Long companyId, LocalDate closedThrough, YearMonth lastClosableMonth, List<Event> events) {

    /**
     * @param closed    {@code false} if it was a reopening
     * @param reason    only in a reopening
     * @param actorName {@code null} if it could not be obtained from User Service
     */
    public record Event(boolean closed, YearMonth month, String reason, UUID actorId, String actorName,
            Instant occurredAt) {

        public Event withActorName(String name) {
            return new Event(closed, month, reason, actorId, name, occurredAt);
        }
    }

    public MonthClosing withEvents(List<Event> named) {
        return new MonthClosing(companyId, closedThrough, lastClosableMonth, named);
    }
}
