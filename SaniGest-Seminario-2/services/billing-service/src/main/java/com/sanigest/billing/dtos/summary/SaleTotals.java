package com.sanigest.billing.dtos.summary;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Sums of all the sales in the filter: total, cash, credit, count, average ticket and outstanding balance.
 * {@code averageTicket = total / count} with HALF_UP to 2 decimals; 0.00 without sales.
 */
public record SaleTotals(
    BigDecimal total,
    BigDecimal cash,
    BigDecimal credit,
    long count,
    BigDecimal averageTicket,
    BigDecimal outstanding
) {

    public static SaleTotals of(BigDecimal total, BigDecimal cash, BigDecimal credit, long count, BigDecimal outstanding) {
        BigDecimal average = count == 0
            ? BigDecimal.ZERO.setScale(2)
            : total.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
        return new SaleTotals(total, cash, credit, count, average, outstanding);
    }
}
