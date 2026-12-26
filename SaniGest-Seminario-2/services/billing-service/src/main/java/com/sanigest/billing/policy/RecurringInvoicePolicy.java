package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.RecurringInvoiceCommand;
import com.sanigest.validation.ValidationErrors;

/** Reglas de una factura recurrente; las líneas siguen las mismas que una factura ({@link InvoicePolicy}). */
public final class RecurringInvoicePolicy {

    public static final int MAX_CREDIT_DAYS = 365;
    static final String END_BEFORE_NEXT = "Debe ser igual o posterior a la próxima factura";

    private RecurringInvoicePolicy() {}

    public static void validate(RecurringInvoiceCommand c, ValidationErrors errors) {
        if (c.customerId() == null) errors.reject("customerId", InvoicePolicy.REQUIRED);
        if (c.frequency() == null) errors.reject("frequency", InvoicePolicy.REQUIRED);
        if (c.nextDate() == null) errors.reject("nextDate", InvoicePolicy.REQUIRED);
        if (c.nextDate() != null && c.endDate() != null && c.endDate().isBefore(c.nextDate())) {
            errors.reject("endDate", END_BEFORE_NEXT);
        }
        if (c.creditDays() < 0 || c.creditDays() > MAX_CREDIT_DAYS) {
            errors.reject("creditDays", "Debe estar entre 0 y " + MAX_CREDIT_DAYS);
        }
        InvoicePolicy.notes(c.notes(), errors);
        InvoicePolicy.lines(c.lines(), errors);
    }
}
