package com.sanigest.gateway.dtos;

/** Totales de los registros que cumplen el filtro (no solo la página; sin borradores). */
public record PurchaseTotalsBody(
    String purchases,
    String expenses,
    String assets,
    String outstanding,
    String paid,
    String total
) {}
