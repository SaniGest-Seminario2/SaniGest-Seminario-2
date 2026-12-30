package com.sanigest.billing.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Edit of a draft with optimistic concurrency: {@code expectedVersion} is the one the client read.
 *
 * @param invoicesPerMonth invoices per month that the company's plan includes; 0 = no limit
 * @param issuer           issuing company; {@code null} in a draft
 */
public record UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth,
        InvoiceIssuer issuer) {

    public UpdateInvoiceCommand {
        Objects.requireNonNull(invoiceId, "invoiceId");
        Objects.requireNonNull(values, "values");
    }

    public UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values) {
        this(invoiceId, expectedVersion, values, 0);
    }

    public UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth) {
        this(invoiceId, expectedVersion, values, invoicesPerMonth, null);
    }

    /** The company's RNC if it invoices electronically; {@code null} with a traditional NCF. */
    public String electronicIssuer() {
        return issuer != null && issuer.electronic() ? issuer.taxId() : null;
    }

    public long companyId() {
        return values.companyId();
    }
}
