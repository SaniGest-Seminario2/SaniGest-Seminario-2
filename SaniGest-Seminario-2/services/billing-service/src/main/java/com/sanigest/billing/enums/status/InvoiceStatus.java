package com.sanigest.billing.enums.status;

/**
 * A draft can be edited; an issued invoice is immutable (corrections will be credit notes or cancellations).
 * {@code OPENING_BALANCE} is not a SaniGest invoice: it is what a customer already owed. It is only a receivable;
 * sales, tax reports and everything that reads invoices filter by {@code ISSUED} and do not see it.
 */
public enum InvoiceStatus {
    DRAFT, ISSUED, OPENING_BALANCE
}
