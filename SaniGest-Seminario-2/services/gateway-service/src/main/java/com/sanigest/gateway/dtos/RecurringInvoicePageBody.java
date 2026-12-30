package com.sanigest.gateway.dtos;

import com.sanigest.contract.billing.v1.RecurrenceFrequency;
import com.sanigest.contract.billing.v1.RecurringInvoiceStatus;
import com.sanigest.gateway.openapi.Values;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** Page of the recurring invoice list ({@code page} 0-based). */
public record RecurringInvoicePageBody(List<Item> items, int page, int size, long totalElements, int totalPages) {

    public record Item(
        String id,
        @Values(of = RecurringInvoiceStatus.class) String status,
        String customerName,
        @Values(of = RecurrenceFrequency.class) String frequency,
        @Nullable String nextDate,
        String total
    ) {}
}
