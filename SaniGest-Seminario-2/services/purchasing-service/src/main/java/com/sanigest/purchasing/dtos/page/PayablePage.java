package com.sanigest.purchasing.dtos.page;

import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.summary.PayableTotals;

/** Page of the accounts payable list plus the totals of the full filter. */
public record PayablePage<T>(PageResult<T> page, PayableTotals totals) {}
