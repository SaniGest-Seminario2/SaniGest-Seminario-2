package com.sanigest.billing.enums;

/** Collection status of an issued invoice. Collections (Accounts receivable) move it; a draft has none. */
public enum PaymentStatus {
    PAID, PENDING, PARTIAL
}
