package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.validation.ValidationErrors;

/** Rules of a recurring invoice; the lines follow the same ones as an invoice ({@link InvoicePolicy}). */
public final class RecurringInvoicePolicy {

    public static final int MAX_CREDIT_DAYS = 365;
    static final String END_BEFORE_NEXT = "endBeforeNextInvoice";

    private RecurringInvoicePolicy() {}

    public static void validate(RecurringInvoiceCommand command, ValidationErrors errors) {
        if (command.customerId() == null) errors.reject("customerId", InvoicePolicy.REQUIRED);
        if (command.frequency() == null) errors.reject("frequency", InvoicePolicy.REQUIRED);
        if (command.nextDate() == null) errors.reject("nextDate", InvoicePolicy.REQUIRED);
        if (command.nextDate() != null && command.endDate() != null && command.endDate().isBefore(command.nextDate())) {
            errors.reject("endDate", END_BEFORE_NEXT);
        }
        if (command.creditDays() < 0 || command.creditDays() > MAX_CREDIT_DAYS) {
            errors.reject("creditDays", "between(min=0|max=" + MAX_CREDIT_DAYS + ")");
        }
        InvoicePolicy.validateNotes(command.notes(), errors);
        InvoicePolicy.validateLines(command.lines(), errors);
    }
}
