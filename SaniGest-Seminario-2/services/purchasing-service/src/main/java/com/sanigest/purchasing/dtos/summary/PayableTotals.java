package com.sanigest.purchasing.dtos.summary;

import java.math.BigDecimal;

/**
 * Balance sums of all the payables in the filter, by aging bucket. {@code overdue = outstanding − current}.
 * {@code paidInRange}: payments dated between {@code from} and {@code to} of the payables that match search, type
 * and supplier.
 */
public record PayableTotals(
    BigDecimal outstanding,
    BigDecimal overdue,
    BigDecimal current,
    BigDecimal d1To30,
    BigDecimal d31To60,
    BigDecimal d61To90,
    BigDecimal d90Plus,
    BigDecimal paidInRange
) {}
