package com.sanigest.billing.dtos;

import java.math.BigDecimal;

/**
 * Sumas de saldo de todas las cuentas del filtro, por tramo de antigüedad. {@code overdue = outstanding − current}.
 * {@code collectedInRange}: cobros con fecha entre {@code from} y {@code to} de las cuentas que cumplen búsqueda y cliente.
 */
public record ReceivableTotals(
    BigDecimal outstanding,
    BigDecimal overdue,
    BigDecimal current,
    BigDecimal d1To30,
    BigDecimal d31To60,
    BigDecimal d61To90,
    BigDecimal d90Plus,
    BigDecimal collectedInRange
) {}
