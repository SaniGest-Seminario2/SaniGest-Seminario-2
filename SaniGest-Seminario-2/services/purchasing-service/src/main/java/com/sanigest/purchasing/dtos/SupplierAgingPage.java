package com.sanigest.purchasing.dtos;

import java.time.LocalDate;

/** Page of the aging of balances per supplier, plus the total of all of them and the "today" it was calculated with. */
public record SupplierAgingPage(PageResult<SupplierAging> page, AgingBalances totals, LocalDate asOf) {}
