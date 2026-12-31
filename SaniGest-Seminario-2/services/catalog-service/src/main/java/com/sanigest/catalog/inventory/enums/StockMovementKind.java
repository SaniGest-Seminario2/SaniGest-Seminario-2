package com.sanigest.catalog.inventory.enums;

/** Cause of a movement in the stock history. */
public enum StockMovementKind {
    /** Initial stock set on creation. */
    INITIAL,
    /** Stock the product already had when the history started being kept. */
    OPENING,
    /** Purchase recorded with the goods received. */
    PURCHASE,
    /** Issued invoice. */
    SALE,
    /** What a credit note returns to the stock. */
    CUSTOMER_RETURN,
    /** What is returned with a supplier's note. */
    SUPPLIER_RETURN,
    /** Manual adjustment or physical count. */
    ADJUSTMENT,
    /** Only the value changes, not the units. */
    REVALUATION
}
