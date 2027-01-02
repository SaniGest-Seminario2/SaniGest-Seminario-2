package com.sanigest.gateway.dtos.common;

import java.util.List;

/** Page of the aging of balances per customer or per supplier. {@code asOf}: the calculation's "today" (YYYY-MM-DD). */
public record AgingPageBody<T>(
    List<T> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    AgingTotalsBody summary,
    String asOf
) {}
