package com.sanigest.gateway.dtos.purchase;

import java.util.List;

/** Page of the list ({@code page} 0-based) plus {@code summary}, calculated over the full filter. */
public record PurchasePageBody(
    List<PurchaseListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    PurchaseTotalsBody summary
) {}
