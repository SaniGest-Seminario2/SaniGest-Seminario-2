package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.HashSet;

/**
 * Form rules of a credit note. What depends on the invoice (lines, remaining quantities, refund) is checked by
 * {@code CreditNoteService} with the row locked.
 */
public final class CreditNotePolicy {

    public static final int MAX_REASON = 500;
    static final String REPEATED = "lineRepeated";

    private CreditNotePolicy() {}

    public static void validate(CreateCreditNoteCommand command, ValidationErrors errors) {
        if (command.reason() == null) errors.reject("reason", PaymentPolicy.REQUIRED);
        else if (command.reason().length() > MAX_REASON) {
            errors.reject("reason", "maxCharacters(max=" + MAX_REASON + ")");
        }
        if (command.invoiceVersion() < 0) errors.reject("invoiceVersion", "notNegativeFeminine");
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", PaymentPolicy.REQUIRED);
        if (command.lines().isEmpty() || command.lines().size() > InvoicePolicy.MAX_LINES) {
            errors.reject("lines", "linesBetween(min=1|max=" + InvoicePolicy.MAX_LINES + ")");
        }
        var seen = new HashSet<Integer>();
        for (int i = 0; i < command.lines().size(); i++) {
            var line = command.lines().get(i);
            if (!seen.add(line.invoiceLine())) errors.reject("lines[" + i + "].line", REPEATED);
            InvoicePolicy.validatePositive(line.quantity(), "lines[" + i + "].quantity", errors);
        }
        String reference = command.refund().reference();
        if (reference != null && reference.length() > PaymentPolicy.MAX_REFERENCE) {
            errors.reject("refundReference", "maxCharacters(max=" + PaymentPolicy.MAX_REFERENCE + ")");
        } else if (command.refund().method() != null && command.refund().method()
            .requiresReference() && reference == null) {
            errors.reject("refundReference", PaymentPolicy.REFERENCE_REQUIRED);
        }
    }
}
