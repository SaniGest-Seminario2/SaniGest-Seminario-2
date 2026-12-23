package com.sanigest.gateway.dtos;

/** Totales de todas las ventas del filtro (no solo la página). Ver docs/sale-api.md. */
public record SaleTotalsBody(
    String total,
    String cash,
    String credit,
    long count,
    String averageTicket,
    String outstanding
) {}
