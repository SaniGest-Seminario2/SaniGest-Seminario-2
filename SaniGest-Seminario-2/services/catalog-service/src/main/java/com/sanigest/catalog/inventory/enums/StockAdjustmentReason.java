package com.sanigest.catalog.inventory.enums;

/** Why the stock is corrected. */
public enum StockAdjustmentReason {
    /** Physical count: it can confirm there are no differences. */
    COUNT,
    /** Damage or expiry. */
    DAMAGE,
    /** Loss or theft. */
    LOSS,
    /** Correction of a recording error. */
    CORRECTION;

    /** Goods that are no longer there: it never adds stock. */
    public boolean onlyDecreases() {
        return this == DAMAGE || this == LOSS;
    }
}
