package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;

/** Saldo pendiente por tramo de antigüedad. */
public record AgingBalances(
    BigDecimal outstanding,
    BigDecimal current,
    BigDecimal d1To30,
    BigDecimal d31To60,
    BigDecimal d61To90,
    BigDecimal d90Plus
) {

    public BigDecimal overdue() {
        return outstanding.subtract(current);
    }
}
