package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;

/**
 * Sumas de los <b>registros</b> que cumplen el filtro (no solo la página; nunca borradores): total por tipo, saldo
 * pendiente, pagado ({@code total − saldo}) y total general.
 */
public record PurchaseTotals(
    BigDecimal purchases,
    BigDecimal expenses,
    BigDecimal assets,
    BigDecimal outstanding,
    BigDecimal paid,
    BigDecimal total
) {}
