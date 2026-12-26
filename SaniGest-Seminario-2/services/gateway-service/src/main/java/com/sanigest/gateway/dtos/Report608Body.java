package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * El 608 de un mes ({@code /companies/{companyId}/reports/608}). {@code records} son las líneas del archivo: una por número
 * con {@code dgiiType}.
 */
public record Report608Body(String month, String taxId, List<Range> ranges, long records) {

    /** @param dgiiType {@code null} en las anteriores a pedirlo: no van en el archivo */
    public record Range(String id, String series, long from, long to, String voidedOn, String dgiiType, String reason) {}
}
