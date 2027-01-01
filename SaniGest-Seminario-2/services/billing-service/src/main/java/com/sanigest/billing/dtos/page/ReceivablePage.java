package com.sanigest.billing.dtos.page;

import com.sanigest.billing.dtos.summary.ReceivableTotals;
import com.sanigest.paging.PageResult;

/** Page of the receivables list plus the totals of the full filter. */
public record ReceivablePage<T>(PageResult<T> page, ReceivableTotals totals) {}
