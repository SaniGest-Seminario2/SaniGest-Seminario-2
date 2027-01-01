package com.sanigest.billing.utils.calculator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class InvoiceCalculatorTest {

    private static BigDecimal d(String value) {
        return new BigDecimal(value);
    }

    @Test
    void roundsHalfUpPerLine() {
        var amounts = InvoiceCalculator.calculateLine(d("3"), d("33.335"), d("10"), d("18"));

        assertEquals(d("100.01"), amounts.subtotal());
        assertEquals(d("10.00"), amounts.discount());
        assertEquals(d("16.20"), amounts.itbis());
        assertEquals(d("106.21"), amounts.total());
    }

    @Test
    void totalsSumRoundedLineAmounts() {
        var first = InvoiceCalculator.calculateLine(d("1"), d("0.05"), d("0"), d("18"));
        var second = InvoiceCalculator.calculateLine(d("1"), d("0.05"), d("0"), d("18"));

        var sum = InvoiceCalculator.sum(List.of(first, second));

        // 0.009 of ITBIS per line rounds to 0.01 on each one before adding up.
        assertEquals(d("0.02"), sum.itbis());
        assertEquals(d("0.12"), sum.total());
    }
}
