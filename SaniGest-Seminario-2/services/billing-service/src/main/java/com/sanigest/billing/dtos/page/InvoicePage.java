package com.sanigest.billing.dtos.page;

import com.sanigest.billing.dtos.summary.InvoiceTotals;
import com.sanigest.paging.PageResult;

/** Page of the list plus the totals of the full filter; {@code totals} is {@code null} if the user cannot see them. */
public record InvoicePage<T>(PageResult<T> page, InvoiceTotals totals) {}
