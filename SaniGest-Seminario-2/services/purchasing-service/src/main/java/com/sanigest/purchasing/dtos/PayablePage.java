package com.sanigest.purchasing.dtos;

import com.sanigest.paging.PageResult;

/** Page of the accounts payable list plus the totals of the full filter. */
public record PayablePage<T>(PageResult<T> page, PayableTotals totals) {}
