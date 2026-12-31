package com.sanigest.billing.dtos;

import com.sanigest.paging.PageResult;

/** Page of the list plus the totals of the full filter; {@code totals} is {@code null} if the user cannot see them. */
public record InvoicePage<T>(PageResult<T> page, InvoiceTotals totals) {}
