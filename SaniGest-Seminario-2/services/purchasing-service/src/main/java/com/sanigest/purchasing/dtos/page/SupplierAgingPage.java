package com.sanigest.purchasing.dtos.page;

import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.summary.AgingBalances;
import com.sanigest.purchasing.dtos.summary.SupplierAging;

import java.time.LocalDate;

/** Page of the aging of balances per supplier, plus the total of all of them and the "today" it was calculated with. */
public record SupplierAgingPage(PageResult<SupplierAging> page, AgingBalances totals, LocalDate asOf) {}
