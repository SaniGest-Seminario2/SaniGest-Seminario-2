package com.sanigest.billing.dtos.summary;

import java.math.BigDecimal;

/**
 * Balance sums of all the receivables in the filter, by aging bucket. {@code overdue = outstanding − current}.
 * {@code collectedInRange}: collections dated between {@code from} and {@code to} of the receivables that match the search
 * and customer.
 */
public record ReceivableTotals(
    BigDecimal outstanding,
    BigDecimal overdue,
    BigDecimal current,
    BigDecimal d1To30,
    BigDecimal d31To60,
    BigDecimal d61To90,
    BigDecimal d90Plus,
    BigDecimal collectedInRange
) {}
