package com.sanigest.billing.utils.time;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

import org.springframework.stereotype.Component;

/**
 * Business "today": the date in the company's time zone. Company Service only accepts {@value #ZONE} in the settings
 * ({@code general.timezone}), so it is not looked up per company; if that changes, this is the only place that
 * resolves it. It uses the service's {@link Clock}: the tests fix it.
 */
@Component
public class BusinessCalendar {

    public static final String ZONE = "America/Santo_Domingo";
    private static final ZoneId ZONE_ID = ZoneId.of(ZONE);

    private final Clock clock;

    public BusinessCalendar(Clock clock) {
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(ZONE_ID));
    }

    /** Business time. */
    public LocalTime time() {
        return LocalTime.now(clock.withZone(ZONE_ID));
    }

    /** Days overdue with an outstanding balance: 0 if it is due today or later. */
    public static int daysOverdue(LocalDate dueDate, LocalDate today) {
        return (int) Math.max(0, ChronoUnit.DAYS.between(dueDate, today));
    }
}
