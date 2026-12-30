package com.sanigest.gateway.dtos;

import java.util.List;

/** Page of the recurring invoice list ({@code page} 0-based). */
public record RecurringInvoicePageBody(List<Item> items, int page, int size, long totalElements, int totalPages) {

    public record Item(String id, String status, String customerName, String frequency, String nextDate, String total) {}
}
