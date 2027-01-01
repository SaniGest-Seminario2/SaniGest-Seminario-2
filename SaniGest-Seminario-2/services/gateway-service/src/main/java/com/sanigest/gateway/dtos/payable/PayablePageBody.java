package com.sanigest.gateway.dtos.payable;

import java.util.List;

/** Page of the list ({@code page} 0-based) plus {@code summary}, calculated over the full filter. */
public record PayablePageBody(
    List<PayableListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    PayableTotalsBody summary
) {}
