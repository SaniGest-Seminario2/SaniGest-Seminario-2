package com.sanigest.purchasing.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Misma regla que la vista previa del frontend: HALF_UP a 2 decimales por línea, totales como suma de redondeados. */
class PurchaseCalculatorTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    @Test
    void roundsEachStepHalfUpPerLine() {
        var amounts = PurchaseCalculator.line(d("3"), d("33.335"), d("10"), d("18"));
        assertEquals(d("100.01"), amounts.subtotal());   // 100.005 → 100.01
        assertEquals(d("10.00"), amounts.discount());    // 10.001 → 10.00
        assertEquals(d("16.20"), amounts.itbis());       // 90.01 × 18 % = 16.2018 → 16.20
        assertEquals(d("106.21"), amounts.total());
    }

    @Test
    void totalsAreTheSumOfAlreadyRoundedLines() {
        var a = PurchaseCalculator.line(d("1"), d("0.005"), d("0"), d("0"));
        var b = PurchaseCalculator.line(d("1"), d("0.005"), d("0"), d("0"));
        assertEquals(d("0.01"), a.total());
        assertEquals(d("0.02"), PurchaseCalculator.sum(List.of(a, b)).total());
    }

    @Test
    void fractionalQuantitiesAreExact() {
        var amounts = PurchaseCalculator.line(d("2.5"), d("0.10"), d("0"), d("18"));
        assertEquals(d("0.25"), amounts.subtotal());
        assertEquals(d("0.05"), amounts.itbis());        // 0.045 → 0.05 (HALF_UP, nunca coma flotante)
        assertEquals(d("0.30"), amounts.total());
    }

    @Test
    void expenseHasNoDiscount() {
        var amounts = PurchaseCalculator.expense(d("1000"), d("18"));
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
