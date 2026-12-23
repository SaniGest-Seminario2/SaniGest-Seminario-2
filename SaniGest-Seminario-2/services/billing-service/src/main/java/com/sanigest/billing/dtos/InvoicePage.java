package com.sanigest.billing.dtos;

/** Página del listado más los totales del filtro completo. */
public record InvoicePage<T>(PageResult<T> page, InvoiceTotals totals) {}
