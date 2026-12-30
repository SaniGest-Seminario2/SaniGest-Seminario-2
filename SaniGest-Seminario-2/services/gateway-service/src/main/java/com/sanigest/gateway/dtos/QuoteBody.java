package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * A quote's record. {@code status}: OPEN, EXPIRED, REJECTED or INVOICED; {@code invoice} is the invoice it was
 * converted into ({@code null} if it was not).
 */
public record QuoteBody(String id, long companyId, String number, String status, String customerId, String customerName,
        String customerTaxId, String issueDate, String validUntil, String notes, List<InvoiceLineBody> lines,
        InvoiceAmountsBody totals, DocumentRefBody invoice, long version, Instant createdAt, Instant updatedAt) {

    /** Without customer, notes or amounts. */
    @Override
    public String toString() {
        return "QuoteBody[id=" + id + ", status=" + status + "]";
    }
}
