package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.CreateCreditNoteCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.HashSet;

/**
 * Reglas de forma de una nota de crédito. Lo que depende de la factura (líneas, cantidades restantes, devolución) lo
 * comprueba {@code CreditNoteService} con la fila bloqueada.
 */
public final class CreditNotePolicy {

    public static final int MAX_REASON = 500;
    static final String REPEATED = "La línea está repetida";

    private CreditNotePolicy() {}

    public static void validate(CreateCreditNoteCommand c, ValidationErrors errors) {
        if (c.reason() == null) errors.reject("reason", PaymentPolicy.REQUIRED);
        else if (c.reason().length() > MAX_REASON) {
            errors.reject("reason", "Debe tener como máximo " + MAX_REASON + " caracteres");
        }
        if (c.invoiceVersion() < 0) errors.reject("invoiceVersion", "No puede ser negativa");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", PaymentPolicy.REQUIRED);
        if (c.lines().isEmpty() || c.lines().size() > InvoicePolicy.MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + InvoicePolicy.MAX_LINES + " líneas");
        }
        var seen = new HashSet<Integer>();
        for (int i = 0; i < c.lines().size(); i++) {
            var line = c.lines().get(i);
            if (!seen.add(line.invoiceLine())) errors.reject("lines[" + i + "].line", REPEATED);
            InvoicePolicy.positive(line.quantity(), "lines[" + i + "].quantity", errors);
        }
        String reference = c.refund().reference();
        if (reference != null && reference.length() > PaymentPolicy.MAX_REFERENCE) {
            errors.reject("refundReference", "Debe tener como máximo " + PaymentPolicy.MAX_REFERENCE + " caracteres");
        } else if (c.refund().method() != null && c.refund().method().requiresReference() && reference == null) {
            errors.reject("refundReference", PaymentPolicy.REFERENCE_REQUIRED);
        }
    }
}
