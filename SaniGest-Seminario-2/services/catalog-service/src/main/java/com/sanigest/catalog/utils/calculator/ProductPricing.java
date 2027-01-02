package com.sanigest.catalog.utils.calculator;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * An item's calculated values, with 2 decimals and HALF_UP rounding. Pure code. The frontend shows the same
 * calculations as a preview ({@code model/pricing.ts}).
 */
public final class ProductPricing {

    private static final int MONEY_SCALE = 2;

    private ProductPricing() {}

    /** Price with ITBIS. {@code taxRate} in %. */
    public static BigDecimal finalPrice(BigDecimal price, BigDecimal taxRate) {
        return round(price.add(price.multiply(taxRate).movePointLeft(2)));
    }

    /** {@code price} with {@code percent} added: {@code -10} is 10 % less. */
    public static BigDecimal adjust(BigDecimal price, BigDecimal percent) {
        return round(price.add(price.multiply(percent).movePointLeft(2)));
    }

    /** Profit per unit; negative if it is sold below cost (allowed). */
    public static BigDecimal grossProfit(BigDecimal price, BigDecimal cost) {
        return round(price.subtract(cost));
    }

    /** Profit over the price, in %; {@code null} with a price of 0. */
    public static BigDecimal grossMargin(BigDecimal price, BigDecimal cost) {
        if (price.signum() == 0) return null;
        return price.subtract(cost).movePointRight(2).divide(price, MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /** Stock valued at cost. */
    public static BigDecimal stockValue(BigDecimal currentStock, BigDecimal cost) {
        return round(currentStock.multiply(cost));
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
