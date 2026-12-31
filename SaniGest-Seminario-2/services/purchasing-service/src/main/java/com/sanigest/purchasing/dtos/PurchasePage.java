package com.sanigest.purchasing.dtos;

import com.sanigest.paging.PageResult;

/** Page of the list plus the totals of the full filter. */
public record PurchasePage<T>(PageResult<T> page, PurchaseTotals totals) {}
