package com.sanigest.purchasing.dtos;

/** Página del listado más los totales del filtro completo. */
public record PurchasePage<T>(PageResult<T> page, PurchaseTotals totals) {}
