package com.sanigest.billing.dtos.command;

import com.sanigest.billing.dtos.integration.InvoiceIssuer;

import java.util.Objects;
import java.util.UUID;

/**
 * Edit of a draft with optimistic concurrency: {@code expectedVersion} is the one the client read.
 *
 * @param invoicesPerMonth invoices per month that the company's plan includes; 0 = no limit
 * @param issuer           issuing company; {@code null} in a draft
 * @param allowNegativeStock the company sells what it does not have
 */
public record UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth,
        InvoiceIssuer issuer, boolean allowNegativeStock) {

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

    /** Without selling what it does not have. */
    public UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values, int invoicesPerMonth,
            InvoiceIssuer issuer) {
        this(invoiceId, expectedVersion, values, invoicesPerMonth, issuer, false);
    }

    /** The company's RNC if it invoices electronically; {@code null} with a traditional NCF. */
    public String electronicIssuer() {
        return issuer != null && issuer.electronic() ? issuer.taxId() : null;
    }

    public long companyId() {
        return values.companyId();
    }
}
