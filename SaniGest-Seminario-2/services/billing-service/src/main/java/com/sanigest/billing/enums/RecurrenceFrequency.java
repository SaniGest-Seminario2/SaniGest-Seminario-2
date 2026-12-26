package com.sanigest.billing.enums;

import java.time.LocalDate;
import java.time.YearMonth;

/** Cada cuánto factura una factura recurrente. */
public enum RecurrenceFrequency {
    MONTHLY(1), BIMONTHLY(2), QUARTERLY(3), SEMIANNUAL(6), ANNUAL(12);

    private final int months;

    RecurrenceFrequency(int months) {
        this.months = months;
    }

    /**
     * La fecha siguiente a {@code date}.
     *
     * @param dayOfMonth día acordado: en un mes que no lo tiene se usa el último, y en el siguiente vuelve al acordado
     */
    public LocalDate next(LocalDate date, int dayOfMonth) {
        var month = YearMonth.from(date).plusMonths(months);
        return month.atDay(Math.min(dayOfMonth, month.lengthOfMonth()));
    }
}
