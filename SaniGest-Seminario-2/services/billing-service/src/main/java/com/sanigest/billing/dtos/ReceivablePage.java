package com.sanigest.billing.dtos;

/** Página del listado de cuentas por cobrar más los totales del filtro completo. */
public record ReceivablePage<T>(PageResult<T> page, ReceivableTotals totals) {}
