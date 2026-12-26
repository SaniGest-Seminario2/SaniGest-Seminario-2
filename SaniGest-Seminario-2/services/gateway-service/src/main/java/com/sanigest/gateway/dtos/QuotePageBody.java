package com.sanigest.gateway.dtos;

import java.util.List;

/** Página del listado de cotizaciones ({@code page} en base 0). */
public record QuotePageBody(List<Item> items, int page, int size, long totalElements, int totalPages) {

    public record Item(String id, String number, String status, String customerName, String issueDate, String validUntil,
        String total) {}
}
