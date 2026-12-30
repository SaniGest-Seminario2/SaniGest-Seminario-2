package com.sanigest.billing.dtos;

/** Page of the receivables list plus the totals of the full filter. */
public record ReceivablePage<T>(PageResult<T> page, ReceivableTotals totals) {}
