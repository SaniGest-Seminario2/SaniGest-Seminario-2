package com.sanigest.gateway.dtos;

import java.util.List;

/** Página de la antigüedad de saldos por cliente o por proveedor. {@code asOf}: el "hoy" del cálculo (AAAA-MM-DD). */
public record AgingPageBody<T>(
    List<T> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    AgingTotalsBody summary,
    String asOf
) {}
