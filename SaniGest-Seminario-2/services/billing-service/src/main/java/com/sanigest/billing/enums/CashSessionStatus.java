package com.sanigest.billing.enums;

/** Status of a cash register shift. A user has at most one OPEN shift per company (index in db/cash.sql). */
public enum CashSessionStatus {
    OPEN, CLOSED
}
