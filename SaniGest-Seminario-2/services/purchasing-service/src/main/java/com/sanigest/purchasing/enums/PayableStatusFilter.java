package com.sanigest.purchasing.enums;

/** Status filter of accounts payable: the payment one, or {@code OVERDUE} (balance > 0 and due date before today). */
public enum PayableStatusFilter {
    PENDING, PARTIAL, PAID, OVERDUE
}
