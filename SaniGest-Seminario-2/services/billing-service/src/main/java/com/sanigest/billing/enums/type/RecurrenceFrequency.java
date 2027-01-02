package com.sanigest.billing.enums.type;

import java.time.LocalDate;
import java.time.YearMonth;

/** How often a recurring invoice bills. */
public enum RecurrenceFrequency {
    MONTHLY(1), BIMONTHLY(2), QUARTERLY(3), SEMIANNUAL(6), ANNUAL(12);

    private final int months;

    RecurrenceFrequency(int months) {
        this.months = months;
    }

    /**
     * The date following {@code date}.
     *
     * @param dayOfMonth agreed day: a month without it uses the last one, and the next month goes back to the agreed
     * one
     */
    public LocalDate next(LocalDate date, int dayOfMonth) {
        var month = YearMonth.from(date).plusMonths(months);
        return month.atDay(Math.min(dayOfMonth, month.lengthOfMonth()));
    }
}
