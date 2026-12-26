package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/**
 * Ficha de una factura recurrente. {@code status}: ACTIVE, PAUSED o FINISHED; {@code nextDate} es {@code null} si terminó,
 * {@code creditDays} 0 si es de contado y {@code lastInvoice}, el último borrador creado.
 */
public record RecurringInvoiceBody(String id, long companyId, String status, String customerId, String customerName,
        String customerTaxId, String frequency, String nextDate, String endDate, int creditDays, String notes,
        List<InvoiceLineBody> lines, InvoiceAmountsBody totals, DocumentRefBody lastInvoice, long version,
        Instant createdAt, Instant updatedAt, String incomeType) {

    /** Sin cliente, notas ni importes. */
    @Override
    public String toString() {
        return "RecurringInvoiceBody[id=" + id + ", status=" + status + "]";
    }
}
