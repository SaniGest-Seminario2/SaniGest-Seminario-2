package com.sanigest.billing.dtos;

import com.sanigest.paging.PageResult;

/** Page of the sales list plus the totals of the full filter. */
public record SalePage<T>(PageResult<T> page, SaleTotals totals) {}
