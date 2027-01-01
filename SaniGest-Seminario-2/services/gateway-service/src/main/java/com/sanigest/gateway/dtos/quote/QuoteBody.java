package com.sanigest.gateway.dtos.quote;

import com.sanigest.contract.billing.v1.QuoteStatus;
import com.sanigest.gateway.dtos.common.DocumentRefBody;
import com.sanigest.gateway.dtos.invoice.InvoiceAmountsBody;
import com.sanigest.gateway.dtos.invoice.InvoiceLineBody;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A quote's record. {@code status}: OPEN, EXPIRED, REJECTED or INVOICED; {@code invoice} is the invoice it was
 * converted into ({@code null} if it was not).
 */
public record QuoteBody(
    String id,
    long companyId,
    String number,
    @AllowedValues(of = QuoteStatus.class) String status,
    String customerId,
    String customerName,
    @Nullable String customerTaxId,
    String issueDate,
    String validUntil,
    @Nullable String notes,
    List<InvoiceLineBody> lines,
    InvoiceAmountsBody totals,
    @Nullable DocumentRefBody invoice,
    long version,
    Instant createdAt,
    Instant updatedAt
) {

    /** Without customer, notes or amounts. */
    @Override
    public String toString() {
        return "QuoteBody[id=" + id + ", status=" + status + "]";
    }
}
