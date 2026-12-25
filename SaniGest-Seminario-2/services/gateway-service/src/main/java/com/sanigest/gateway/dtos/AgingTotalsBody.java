package com.sanigest.gateway.dtos;

/** Saldo pendiente por días de atraso, de todas las filas (no solo la página). */
public record AgingTotalsBody(
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus
) {}
