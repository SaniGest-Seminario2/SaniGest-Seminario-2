package com.sanigest.billing.dtos.page;

import com.sanigest.billing.dtos.summary.SaleTotals;
import com.sanigest.paging.PageResult;

/** Page of the sales list plus the totals of the full filter. */
public record SalePage<T>(PageResult<T> page, SaleTotals totals) {}
