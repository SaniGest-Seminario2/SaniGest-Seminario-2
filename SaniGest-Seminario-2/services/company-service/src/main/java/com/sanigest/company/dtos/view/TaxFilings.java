package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.type.TaxForm;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * What the company marked as filed with the DGII in a month.
 *
 * @param filings the current ones, at most one per form
 * @param events  the month's history, the most recent first
 */
public record TaxFilings(Long companyId, YearMonth month, List<Event> filings, List<Event> events) {

    /**
     * @param filedOn   {@code null} if the mark was removed
     * @param actorName {@code null} if it could not be obtained from User Service
     */
    public record Event(TaxForm form, LocalDate filedOn, UUID actorId, String actorName, Instant occurredAt) {

        public Event withActorName(String name) {
            return new Event(form, filedOn, actorId, name, occurredAt);
        }
    }

    public TaxFilings map(UnaryOperator<Event> change) {
        return new TaxFilings(companyId, month, filings.stream().map(change).toList(), events.stream().map(change).toList());
    }
}
