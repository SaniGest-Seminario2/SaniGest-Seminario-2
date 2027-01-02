package com.sanigest.gateway.dtos.invoice;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Page of the list ({@code page} 0-based) plus {@code summary}, calculated over the full filter; {@code null} if the user
 * does not have {@code SALES_READ}.
 */
public record InvoicePageBody(
    List<InvoiceListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    @Nullable InvoiceTotalsBody summary
) {}
