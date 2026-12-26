package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Rangos de comprobantes de la empresa. {@code rangeEnd} y {@code expiresOn} son {@code null} sin rango cargado o sin
 * vencimiento; {@code simulatedResult}, si el proveedor electrónico no es el simulado.
 */
public record FiscalSequencesBody(List<Sequence> sequences, boolean electronicAvailable, String simulatedResult,
        List<Voided> voids) {

    public record Sequence(String series, long next, Long rangeEnd, String expiresOn) {}

    /** Números anulados; {@code status} es {@code null} en las series tradicionales, y {@code dgiiType}, en las electrónicas. */
    public record Voided(String id, String series, long from, long to, String reason, String createdBy, Instant createdAt,
            String status, String message, String dgiiType) {}
}
