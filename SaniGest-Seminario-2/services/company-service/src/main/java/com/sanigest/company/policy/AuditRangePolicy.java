package com.sanigest.company.policy;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/** Days of the audit log that are read at once. */
public final class AuditRangePolicy {

    public static final int MAX_DAYS = 366;

    private AuditRangePolicy() {}

    /** First day when only the last one is given: the longest range that ends on it. */
    public static LocalDate defaultStart(LocalDate end) {
        return end.minusDays(MAX_DAYS - 1);
    }

    /** {@code field: code} of the problem, if there is one. Both days count. */
    public static Optional<String> findViolation(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) return Optional.of("from: fromAfterTo");
        return ChronoUnit.DAYS.between(from, to) >= MAX_DAYS ? Optional.of("to: rangeTooLong(days=" + MAX_DAYS + ")")
            : Optional.empty();
    }
}
