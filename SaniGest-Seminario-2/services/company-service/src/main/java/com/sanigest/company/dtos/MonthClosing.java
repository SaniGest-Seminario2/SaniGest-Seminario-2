package com.sanigest.company.dtos;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Cierre de mes de la empresa.
 *
 * @param closedThrough     último día cerrado; {@code null} si no hay ninguno
 * @param lastClosableMonth el último mes terminado
 * @param events            los más recientes primero
 */
public record MonthClosing(Long companyId, LocalDate closedThrough, YearMonth lastClosableMonth, List<Event> events) {

    /**
     * @param closed    {@code false} si fue una reapertura
     * @param reason    solo en una reapertura
     * @param actorName {@code null} si no se pudo obtener de User Service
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
