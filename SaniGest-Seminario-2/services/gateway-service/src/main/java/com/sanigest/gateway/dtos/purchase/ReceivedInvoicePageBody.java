package com.sanigest.gateway.dtos.purchase;

import java.util.List;

/** Page of the list ({@code page} 0-based). Without {@code available} there is nobody to receive invoices yet. */
public record ReceivedInvoicePageBody(List<ReceivedInvoiceBody> items, int page, int size, long totalElements,
    int totalPages, boolean available, boolean simulated) {}
