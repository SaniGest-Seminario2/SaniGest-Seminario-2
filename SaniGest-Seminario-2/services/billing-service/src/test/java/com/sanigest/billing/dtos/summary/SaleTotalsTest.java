package com.sanigest.billing.dtos.summary;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** Average ticket: total / count with HALF_UP to 2 decimals, without floating point. */
class SaleTotalsTest {

    private static BigDecimal average(String total, long count) {
        return SaleTotals.of(new BigDecimal(total), BigDecimal.ZERO, BigDecimal.ZERO, count, BigDecimal.ZERO)
            .averageTicket();
    }

    @Test
    void roundsHalfUpToCents() {
        assertEquals(new BigDecimal("3.33"), average("10.00", 3));
        assertEquals(new BigDecimal("6.67"), average("20.00", 3));
        assertEquals(new BigDecimal("0.03"), average("0.05", 2));
        assertEquals(new BigDecimal("2624.00"), average("7872.00", 3));
    }

    @Test
    void withoutSalesItIsZero() {
        assertEquals(new BigDecimal("0.00"), average("0.00", 0));
    }
}
