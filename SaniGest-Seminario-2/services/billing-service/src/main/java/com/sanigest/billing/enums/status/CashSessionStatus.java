package com.sanigest.billing.enums.status;

/** Status of a cash register shift. A user has at most one OPEN shift per company ({@code uk_cash_sessions_one_open}). */
public enum CashSessionStatus {
    OPEN, CLOSED
}
