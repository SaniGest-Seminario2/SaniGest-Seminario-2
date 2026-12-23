package com.sanigest.billing.dtos;

/** Página del listado de ventas más los totales del filtro completo. */
public record SalePage<T>(PageResult<T> page, SaleTotals totals) {}
