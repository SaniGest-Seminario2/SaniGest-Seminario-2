package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Declaraciones de un mes marcadas como presentadas (docs/tax-filings.md).
 *
 * @param month   AAAA-MM
 * @param filings los vigentes, a lo sumo uno por formato
 * @param events  historial del mes, los más recientes primero
 */
public record TaxFilingsBody(long companyId, String month, List<Event> filings, List<Event> events) {

    /**
     * @param form      {@code 606}, {@code 607}, {@code 608} o {@code IT1}
     * @param action    {@code FILED} o {@code UNDONE}
     * @param filedOn   {@code null} si se quitó la marca
     * @param actorName {@code null} si no se pudo obtener
     */
    public record Event(String form, String action, String filedOn, String actorName, String occurredAt) {}
}
