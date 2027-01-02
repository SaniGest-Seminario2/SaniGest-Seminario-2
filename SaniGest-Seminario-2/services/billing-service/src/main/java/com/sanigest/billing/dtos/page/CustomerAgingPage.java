package com.sanigest.billing.dtos.page;

import com.sanigest.billing.dtos.summary.AgingBalances;
import com.sanigest.billing.dtos.summary.CustomerAging;
import com.sanigest.paging.PageResult;

import java.time.LocalDate;

/** Page of the aging of balances per customer, plus the total of all of them and the "today" it was calculated with. */
public record CustomerAgingPage(PageResult<CustomerAging> page, AgingBalances totals, LocalDate asOf) {}
