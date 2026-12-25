package com.sanigest.billing.dtos;

import java.time.LocalDate;

/**
 * Rango de comprobantes de una serie.
 *
 * @param next      próximo número que se emitirá
 * @param rangeEnd  último número autorizado; {@code null} sin rango cargado
 * @param expiresOn {@code null} si no vence
 */
public record FiscalSequence(String series, long next, Long rangeEnd, LocalDate expiresOn) {}
