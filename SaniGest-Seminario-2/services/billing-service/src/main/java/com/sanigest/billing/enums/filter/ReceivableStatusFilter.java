package com.sanigest.billing.enums.filter;

/** Status filter for receivables: the payment one, or {@code OVERDUE} (balance > 0 and due date before today). */
public enum ReceivableStatusFilter {
    PENDING, PARTIAL, PAID, OVERDUE
}
