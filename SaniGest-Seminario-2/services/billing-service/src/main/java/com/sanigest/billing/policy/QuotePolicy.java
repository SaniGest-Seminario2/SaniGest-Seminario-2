package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.QuoteCommand;
import com.sanigest.validation.ValidationErrors;

/** Rules of a quote; the lines follow the same ones as an invoice ({@link InvoicePolicy}). */
public final class QuotePolicy {

    private QuotePolicy() {}

    public static void validate(QuoteCommand c, ValidationErrors errors) {
        if (c.customerId() == null) errors.reject("customerId", InvoicePolicy.REQUIRED);
        if (c.validUntil() == null) errors.reject("validUntil", InvoicePolicy.REQUIRED);
        InvoicePolicy.notes(c.notes(), errors);
        InvoicePolicy.lines(c.lines(), errors);
    }
}
