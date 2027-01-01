package com.sanigest.gateway.dtos.sale;

import java.util.List;

/** Page of the sales list ({@code page} 0-based) plus {@code summary}, calculated over the full filter. */
public record SalePageBody(
    List<SaleBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    SaleTotalsBody summary
) {}
