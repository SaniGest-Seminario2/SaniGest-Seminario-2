package com.sanigest.company.policy;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class AuditRangePolicyTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 2);

    @Test
    void aRangeHas366DaysAtMost() {
        assertEquals(Optional.empty(), AuditRangePolicy.findViolation(TODAY, TODAY));
        assertEquals(Optional.empty(), AuditRangePolicy.findViolation(TODAY.minusDays(365), TODAY));
        assertEquals(Optional.of("to: rangeTooLong(days=366)"), AuditRangePolicy.findViolation(TODAY.minusDays(366), TODAY));
        assertEquals(Optional.of("from: fromAfterTo"), AuditRangePolicy.findViolation(TODAY.plusDays(1), TODAY));
        assertEquals(Optional.empty(), AuditRangePolicy.findViolation(AuditRangePolicy.defaultStart(TODAY), TODAY));
    }
}
