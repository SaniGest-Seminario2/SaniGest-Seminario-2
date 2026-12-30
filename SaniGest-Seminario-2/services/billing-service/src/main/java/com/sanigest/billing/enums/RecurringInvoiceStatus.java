package com.sanigest.billing.enums;

/** Status of a recurring invoice. {@code FINISHED}: the next date is past the end date. */
public enum RecurringInvoiceStatus {
    ACTIVE, PAUSED, FINISHED
}
