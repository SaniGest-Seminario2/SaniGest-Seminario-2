package com.sanigest.billing.dtos;

import com.sanigest.paging.PageResult;

import java.util.List;

/** Page of income and expenses, the summary of the full filter and the balances per account of its period. */
public record MovementPage<T>(PageResult<T> page, MovementSummary summary, List<AccountBalance> balances) {}
