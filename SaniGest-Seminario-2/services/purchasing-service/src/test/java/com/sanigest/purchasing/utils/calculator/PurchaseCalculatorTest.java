package com.sanigest.purchasing.utils.calculator;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Same rule as the frontend's preview: HALF_UP to 2 decimals per line, totals as a sum of rounded amounts. */
class PurchaseCalculatorTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    @Test
    void roundsEachStepHalfUpPerLine() {
        var amounts = PurchaseCalculator.calculateLine(d("3"), d("33.335"), d("10"), d("18"));
        assertEquals(d("100.01"), amounts.subtotal());   // 100.005 → 100.01
        assertEquals(d("10.00"), amounts.discount());    // 10.001 → 10.00
        assertEquals(d("16.20"), amounts.itbis());       // 90.01 × 18 % = 16.2018 → 16.20
        assertEquals(d("106.21"), amounts.total());
    }

    @Test
    void totalsAreTheSumOfAlreadyRoundedLines() {
        var firstAmounts = PurchaseCalculator.calculateLine(d("1"), d("0.005"), d("0"), d("0"));
        var secondAmounts = PurchaseCalculator.calculateLine(d("1"), d("0.005"), d("0"), d("0"));
        assertEquals(d("0.01"), firstAmounts.total());
        assertEquals(d("0.02"), PurchaseCalculator.sum(List.of(firstAmounts, secondAmounts)).total());
    }

    @Test
    void fractionalQuantitiesAreExact() {
        var amounts = PurchaseCalculator.calculateLine(d("2.5"), d("0.10"), d("0"), d("18"));
        assertEquals(d("0.25"), amounts.subtotal());
        assertEquals(d("0.05"), amounts.itbis());        // 0.045 → 0.05 (HALF_UP, never floating point)
        assertEquals(d("0.30"), amounts.total());
    }

    @Test
    void expenseHasNoDiscount() {
        var amounts = PurchaseCalculator.calculateExpense(d("1000"), d("18"));
        assertEquals(d("1000.00"), amounts.subtotal());
        assertEquals(d("0.00"), amounts.discount());
        assertEquals(d("180.00"), amounts.itbis());
        assertEquals(d("1180.00"), amounts.total());
    }

    @Test
    void emptySumIsZero() {
        assertEquals(d("0.00"), PurchaseCalculator.sum(List.of()).total());
    }
}
