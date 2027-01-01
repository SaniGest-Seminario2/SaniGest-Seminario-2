package com.sanigest.purchasing.dtos.page;

import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.summary.PurchaseTotals;

/** Page of the list plus the totals of the full filter. */
public record PurchasePage<T>(PageResult<T> page, PurchaseTotals totals) {}
