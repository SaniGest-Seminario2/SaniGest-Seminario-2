package com.sanigest.gateway.dtos.receivable;

import java.util.List;

/** Page of the list ({@code page} 0-based) plus {@code summary}, calculated over the full filter. */
public record ReceivablePageBody(
    List<ReceivableListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    ReceivableTotalsBody summary
) {}
