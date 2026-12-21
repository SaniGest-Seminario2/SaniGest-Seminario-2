package com.sanigest.gateway.dtos;

import java.util.List;

/** Página del listado ({@code page} en base 0) más {@code summary}, calculado sobre el filtro completo. */
public record PurchasePageBody(
    List<PurchaseListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    PurchaseTotalsBody summary
) {}
