package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Sumas de todas las ventas del filtro: total, contado, crédito, cantidad, ticket promedio y saldo pendiente.
 * {@code averageTicket = total / count} con HALF_UP a 2 decimales; 0.00 sin ventas.
 */
public record SaleTotals(
    BigDecimal total,
    BigDecimal cash,
    BigDecimal credit,
    long count,
    BigDecimal averageTicket,
    BigDecimal outstanding
) {

    public static SaleTotals of(BigDecimal total, BigDecimal cash, BigDecimal credit, long count, BigDecimal outstanding) {
        BigDecimal average = count == 0
            ? BigDecimal.ZERO.setScale(2)
            : total.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
        return new SaleTotals(total, cash, credit, count, average, outstanding);
    }
}
