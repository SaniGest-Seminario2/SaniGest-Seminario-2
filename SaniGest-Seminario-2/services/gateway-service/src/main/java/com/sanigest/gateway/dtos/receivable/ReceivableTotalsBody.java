package com.sanigest.gateway.dtos.receivable;

/**
 * Totals of all the receivables in the filter (not only the page). The names {@code d1_30}... are those of the REST
 * contract (docs/receivable-api.md).
 */
public record ReceivableTotalsBody(
    String outstanding,
    String overdue,
    String current,
    String d1_30,
    String d31_60,
    String d61_90,
    String d90Plus,
    String collectedInRange
) {}
