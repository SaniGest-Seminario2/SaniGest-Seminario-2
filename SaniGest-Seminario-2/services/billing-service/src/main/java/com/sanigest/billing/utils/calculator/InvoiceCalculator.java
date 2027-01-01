package com.sanigest.billing.utils.calculator;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Invoice amounts in exact decimal arithmetic. HALF_UP rounding to 2 decimals <b>per line</b>; the totals are the sum
 * of the already rounded amounts (the same rule as purchases and as the frontend preview,
 * {@code src/shared/lib/decimal.ts}):
 * <pre>
 * subtotal  = round2(quantity × price)
 * discount  = round2(subtotal × discount% / 100)
 * itbis     = round2((subtotal − discount) × rate / 100)
 * total     = subtotal − discount + itbis
 * </pre>
 */
public final class InvoiceCalculator {

    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private InvoiceCalculator() {}

    public record Amounts(BigDecimal subtotal, BigDecimal discount, BigDecimal itbis, BigDecimal total) {

        public static final Amounts NONE = new Amounts(ZERO, ZERO, ZERO, ZERO);

        Amounts plus(Amounts other) {
            return new Amounts(subtotal.add(other.subtotal), discount.add(other.discount), itbis.add(other.itbis),
                total.add(other.total));
        }
    }

    public static Amounts calculateLine(BigDecimal quantity, BigDecimal unitPrice, BigDecimal discountPercent,
            BigDecimal itbisRate) {
        BigDecimal subtotal = roundToCents(quantity.multiply(unitPrice));
        BigDecimal discount = roundToCents(percentOf(subtotal, discountPercent));
        BigDecimal itbis = roundToCents(percentOf(subtotal.subtract(discount), itbisRate));
        return new Amounts(subtotal, discount, itbis, subtotal.subtract(discount).add(itbis));
    }

    public static Amounts sum(List<Amounts> amounts) {
        return amounts.stream().reduce(Amounts.NONE, Amounts::plus);
    }

    /** Exact division by 100: moving the decimal point does not round. */
    private static BigDecimal percentOf(BigDecimal value, BigDecimal rate) {
        return value.multiply(rate).movePointLeft(2);
    }

    public static BigDecimal roundToCents(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
