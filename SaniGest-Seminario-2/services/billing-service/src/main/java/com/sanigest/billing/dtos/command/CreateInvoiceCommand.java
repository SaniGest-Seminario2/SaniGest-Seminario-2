package com.sanigest.billing.dtos.command;

import com.sanigest.billing.dtos.integration.InvoiceIssuer;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/**
 * Idempotent creation: the same {@code idempotencyKey} in the company returns the invoice created the first
 * time.
 *
 * @param invoicesPerMonth invoices per month that the company's plan includes; 0 = no limit
 * @param issuer           issuing company; {@code null} in a draft
 * @param allowNegativeStock the company sells what it does not have
 */
public record CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey, int invoicesPerMonth,
        InvoiceIssuer issuer, boolean allowNegativeStock) {

    public CreateInvoiceCommand {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey) {
        this(values, idempotencyKey, 0);
    }

    public CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey, int invoicesPerMonth) {
        this(values, idempotencyKey, invoicesPerMonth, null);
    }

    /** Without selling what it does not have. */
    public CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey, int invoicesPerMonth,
            InvoiceIssuer issuer) {
        this(values, idempotencyKey, invoicesPerMonth, issuer, false);
    }

    /**
     * Id of the invoice, derived from the key: retries and simultaneous submissions with the same key share the stock
     * reservation, which is identified by the invoice.
     */
    public UUID invoiceId() {
        return UUID.nameUUIDFromBytes(("invoice:" + companyId() + ":" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
    }

    /** The company's RNC if it invoices electronically; {@code null} with a traditional NCF. */
    public String electronicIssuer() {
        return issuer != null && issuer.electronic() ? issuer.taxId() : null;
    }

    public long companyId() {
        return values.companyId();
    }
}
