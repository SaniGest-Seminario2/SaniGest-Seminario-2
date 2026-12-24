package com.sanigest.billing.dtos;

/** Página del listado más los totales del filtro completo; {@code totals} es {@code null} si el usuario no puede verlos. */
public record InvoicePage<T>(PageResult<T> page, InvoiceTotals totals) {}
