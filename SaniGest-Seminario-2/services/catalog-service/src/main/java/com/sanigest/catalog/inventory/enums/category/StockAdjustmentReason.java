package com.sanigest.catalog.inventory.enums.category;

/** Why the stock is corrected. */
public enum StockAdjustmentReason {
    /** Physical count: it can confirm there are no differences. */
    COUNT,
    /** Damaged goods. */
    DAMAGE,
    /** Loss or theft. */
    LOSS,
    /** Correction of a recording error. */
    CORRECTION,
    /** Its expiry date has passed. By lot, only the expired ones. */
    EXPIRED;

    /** Goods that are no longer there: it never adds stock. */
    public boolean onlyDecreases() {
        return this == DAMAGE || this == LOSS || this == EXPIRED;
    }
}
