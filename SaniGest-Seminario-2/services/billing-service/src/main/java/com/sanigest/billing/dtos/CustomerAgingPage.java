package com.sanigest.billing.dtos;

import java.time.LocalDate;

/** Página de la antigüedad de saldos por cliente, más el total de todos y el "hoy" con que se calculó. */
public record CustomerAgingPage(PageResult<CustomerAging> page, AgingBalances totals, LocalDate asOf) {}
