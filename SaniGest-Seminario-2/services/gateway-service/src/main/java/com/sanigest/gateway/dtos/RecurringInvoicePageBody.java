package com.sanigest.gateway.dtos;

import java.util.List;

/** Página del listado de facturas recurrentes ({@code page} en base 0). */
public record RecurringInvoicePageBody(List<Item> items, int page, int size, long totalElements, int totalPages) {

    public record Item(String id, String status, String customerName, String frequency, String nextDate, String total) {}
}
