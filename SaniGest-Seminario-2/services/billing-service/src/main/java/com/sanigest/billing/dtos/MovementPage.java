package com.sanigest.billing.dtos;

import java.util.List;

/** Página de ingresos y egresos, el resumen del filtro completo y los saldos por cuenta de su período. */
public record MovementPage<T>(PageResult<T> page, MovementSummary summary, List<AccountBalance> balances) {}
