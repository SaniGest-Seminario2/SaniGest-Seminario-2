package com.sanigest.gateway.dtos;

/**
 * Totales de todas las cuentas del filtro (no solo la página). Los nombres {@code d1_30}... son los del contrato REST
 * (docs/payable-api.md), los mismos que en cuentas por cobrar.
 */
public record PayableTotalsBody(
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus,
    String paidInRange
) {}
