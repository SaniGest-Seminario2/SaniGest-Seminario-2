package com.sanigest.gateway.dtos;

import java.util.List;

/** Página del listado ({@code page} en base 0). Sin {@code available} no hay quien reciba facturas todavía. */
public record ReceivedInvoicePageBody(List<ReceivedInvoiceBody> items, int page, int size, long totalElements,
    int totalPages, boolean available, boolean simulated) {}
