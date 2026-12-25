package com.sanigest.billing.enums;

/** Estado de un turno de caja. Un usuario tiene como máximo un turno OPEN por empresa (índice en db/cash.sql). */
public enum CashSessionStatus {
    OPEN, CLOSED
}
