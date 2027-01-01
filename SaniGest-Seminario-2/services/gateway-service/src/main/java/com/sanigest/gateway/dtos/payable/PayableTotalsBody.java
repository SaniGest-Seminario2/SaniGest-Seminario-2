package com.sanigest.gateway.dtos.payable;

/**
 * Totals of all the payables in the filter (not only the page). The names {@code d1_30}... are those of the REST
 * contract (docs/payable-api.md), the same as in accounts receivable.
 */
public record PayableTotalsBody(
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus,
    String paidInRange
) {}
