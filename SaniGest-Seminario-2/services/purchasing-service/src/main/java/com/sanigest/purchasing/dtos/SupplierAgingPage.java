package com.sanigest.purchasing.dtos;

import java.time.LocalDate;

/** Página de la antigüedad de saldos por proveedor, más el total de todos y el "hoy" con que se calculó. */
public record SupplierAgingPage(PageResult<SupplierAging> page, AgingBalances totals, LocalDate asOf) {}
