package com.sanigest.catalog.enums;

/** Cause of a movement in the stock history. */
public enum StockMovementKind {
    /** Initial stock set on creation. */
    INITIAL,
    /** Stock the product already had when the history started being kept (db/stock-history.sql). */
    OPENING,
    /** Purchase recorded with the goods received. */
    PURCHASE,
    /** Issued invoice. */
    SALES_INVOICE,
    /** Manual adjustment or physical count. */
    ADJUSTMENT
}
