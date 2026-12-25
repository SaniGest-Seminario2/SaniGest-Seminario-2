package com.sanigest.gateway.dtos;

import java.util.List;

/** Página del listado de ventas ({@code page} en base 0) más {@code summary}, calculado sobre el filtro completo. */
public record SalePageBody(
    List<SaleBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    SaleTotalsBody summary
) {}
