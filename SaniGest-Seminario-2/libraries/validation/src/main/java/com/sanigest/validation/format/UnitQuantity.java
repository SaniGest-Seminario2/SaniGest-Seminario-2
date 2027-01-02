package com.sanigest.validation.format;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Quantities of a product in one of its units: a document says 2 boxes, and its stock is counted in the product's own unit, 24. The
 * factor is how many of its own unit each one holds: 12.
 */
public final class UnitQuantity {

    private static final int DECIMALS = 4;
    /** The most a quantity of 4 decimals can be away from the one that whoever wrote it had in mind. */
    private static final BigDecimal ROUNDING = new BigDecimal("0.00005");

    private UnitQuantity() {}

    /**
     * {@code quantity} in the product's own unit. One bottle of a box of 12 can only be written as 0.0833 boxes: it is 1, not 0.9996.
     */
    public static BigDecimal toOwnUnit(BigDecimal quantity, BigDecimal factor) {
        var exact = quantity.multiply(factor);
        if (quantity.stripTrailingZeros().scale() >= DECIMALS) {
            var whole = exact.setScale(0, RoundingMode.HALF_UP);
            if (whole.signum() != 0 && exact.subtract(whole).abs().compareTo(factor.multiply(ROUNDING)) <= 0) exact = whole;
        }
        return exact.setScale(DECIMALS, RoundingMode.HALF_UP);
    }

    /** How much of the unit there is in {@code quantity} of the product's own one, never more than what there is. */
    public static BigDecimal fromOwnUnit(BigDecimal quantity, BigDecimal factor) {
        return quantity.divide(factor, DECIMALS, RoundingMode.FLOOR);
    }
}
