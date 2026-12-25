package com.sanigest.gateway.dtos;

import java.util.List;

/**
 * Página del listado ({@code page} en base 0) más {@code summary}, calculado sobre el filtro completo; {@code null} si el
 * usuario no tiene {@code SALES_READ}.
 */
public record InvoicePageBody(
    List<InvoiceListItemBody> items,
    int page,
    int size,
    long totalElements,
    int totalPages,
    InvoiceTotalsBody summary
) {}
