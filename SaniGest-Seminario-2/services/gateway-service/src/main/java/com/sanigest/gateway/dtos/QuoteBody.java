package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Ficha de una cotización. {@code status}: OPEN, EXPIRED, REJECTED o INVOICED; {@code invoice} es la factura en que se
 * convirtió ({@code null} si no).
 */
public record QuoteBody(String id, long companyId, String number, String status, String customerId, String customerName,
        String customerTaxId, String issueDate, String validUntil, String notes, List<InvoiceLineBody> lines,
        InvoiceAmountsBody totals, DocumentRefBody invoice, long version, Instant createdAt, Instant updatedAt) {

    /** Sin cliente, notas ni importes. */
    @Override
    public String toString() {
        return "QuoteBody[id=" + id + ", status=" + status + "]";
    }
}
