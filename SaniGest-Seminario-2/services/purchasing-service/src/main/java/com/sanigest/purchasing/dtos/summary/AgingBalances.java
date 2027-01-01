package com.sanigest.purchasing.dtos.summary;

import java.math.BigDecimal;

/** Outstanding balance by aging bucket. */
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
