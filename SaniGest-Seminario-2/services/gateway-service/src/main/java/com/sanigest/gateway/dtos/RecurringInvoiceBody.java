package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Record of a recurring invoice. {@code status}: ACTIVE, PAUSED or FINISHED; {@code nextDate} is {@code null} if it
 * finished, {@code creditDays} 0 if it is cash and {@code lastInvoice}, the last draft created.
 */
public record RecurringInvoiceBody(String id, long companyId, String status, String customerId, String customerName,
        String customerTaxId, String frequency, String nextDate, String endDate, int creditDays, String notes,
        List<InvoiceLineBody> lines, InvoiceAmountsBody totals, DocumentRefBody lastInvoice, long version,
        Instant createdAt, Instant updatedAt, String incomeType) {

    /** Without customer, notes or amounts. */
    @Override
    public String toString() {
        return "RecurringInvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
