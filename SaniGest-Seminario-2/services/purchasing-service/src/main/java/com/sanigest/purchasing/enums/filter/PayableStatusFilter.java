package com.sanigest.purchasing.enums.filter;

/** Status filter of accounts payable: the payment one, or {@code OVERDUE} (balance > 0 and due date before today). */
public enum PayableStatusFilter {
    PENDING, PARTIAL, PAID, OVERDUE
}
