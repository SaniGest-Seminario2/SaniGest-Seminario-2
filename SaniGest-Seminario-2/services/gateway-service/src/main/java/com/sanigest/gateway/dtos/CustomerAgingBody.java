package com.sanigest.gateway.dtos;

/** Fila de la antigüedad de saldos: lo que debe un cliente, por días de atraso. */
public record CustomerAgingBody(
    String customerId,
    String customerName,
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus
) {}
