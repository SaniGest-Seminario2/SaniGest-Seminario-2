package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.validation.ValidationErrors;

/** Rules of a quote; the lines follow the same ones as an invoice ({@link InvoicePolicy}). */
public final class QuotePolicy {

    private QuotePolicy() {}

    public static void validate(QuoteCommand command, ValidationErrors errors) {
        if (command.customerId() == null) errors.reject("customerId", InvoicePolicy.REQUIRED);
        if (command.validUntil() == null) errors.reject("validUntil", InvoicePolicy.REQUIRED);
        InvoicePolicy.validateNotes(command.notes(), errors);
        InvoicePolicy.validateLines(command.lines(), errors);
    }
}
