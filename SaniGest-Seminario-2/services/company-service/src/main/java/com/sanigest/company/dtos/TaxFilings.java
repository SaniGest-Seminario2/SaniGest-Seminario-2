package com.sanigest.company.dtos;

import com.sanigest.company.enums.TaxForm;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Lo que la empresa marcó como presentado a la DGII en un mes.
 *
 * @param filings los vigentes, a lo sumo uno por formato
 * @param events  historial del mes, los más recientes primero
 */
public record TaxFilings(Long companyId, YearMonth month, List<Event> filings, List<Event> events) {

    /**
     * @param filedOn   {@code null} si se quitó la marca
     * @param actorName {@code null} si no se pudo obtener de User Service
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
