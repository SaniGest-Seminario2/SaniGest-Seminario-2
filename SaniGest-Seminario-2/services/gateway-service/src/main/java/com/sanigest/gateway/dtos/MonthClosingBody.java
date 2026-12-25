package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Cierre de mes (docs/month-close.md).
 *
 * @param closedThrough     último día cerrado; {@code null} si nada está cerrado
 * @param lastClosableMonth AAAA-MM: el último mes terminado
 * @param events            los más recientes primero
 */
public record MonthClosingBody(long companyId, String closedThrough, String lastClosableMonth, List<Event> events) {

    /**
     * @param action    {@code CLOSED} o {@code REOPENED}
     * @param reason    {@code null} en un cierre
     * @param actorName {@code null} si no se pudo obtener
     */
    public record Event(String action, String month, String reason, String actorName, String occurredAt) {}
}
