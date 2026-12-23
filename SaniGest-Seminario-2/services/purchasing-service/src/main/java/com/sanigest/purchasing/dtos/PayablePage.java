package com.sanigest.purchasing.dtos;

/** Página del listado de cuentas por pagar más los totales del filtro completo. */
public record PayablePage<T>(PageResult<T> page, PayableTotals totals) {}
