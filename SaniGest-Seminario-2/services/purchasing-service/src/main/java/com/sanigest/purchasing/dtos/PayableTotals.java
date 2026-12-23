package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;

/**
 * Sumas de saldo de todas las cuentas del filtro, por tramo de antigüedad. {@code overdue = outstanding − current}.
 * {@code paidInRange}: pagos con fecha entre {@code from} y {@code to} de las cuentas que cumplen búsqueda, tipo y
 * proveedor.
 */
public record PayableTotals(
    BigDecimal outstanding,
    BigDecimal overdue,
    BigDecimal current,
    BigDecimal d1To30,
    BigDecimal d31To60,
    BigDecimal d61To90,
    BigDecimal d90Plus,
    BigDecimal paidInRange
) {}
