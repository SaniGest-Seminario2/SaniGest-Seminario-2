package com.sanigest.billing.dtos.report;

import com.sanigest.billing.enums.type.VoidType;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** A month's 608: traditional numbers voided in it. {@code taxId} as in {@link Report607}. */
public record Report608(YearMonth month, String taxId, List<Range> ranges) {

    /** @param type {@code null} in those from before it was requested: they do not go in the file */
    public record Range(UUID id, String series, long from, long to, LocalDate voidedOn, VoidType type, String reason) {

        public long count() {
            return to - from + 1;
        }
    }

    /** The ones the file admits. */
    public List<Range> valid() {
        return ranges.stream().filter(range -> range.type() != null).toList();
    }

    /** Lines of the file: one per number. */
    public long records() {
        return valid().stream().mapToLong(Range::count).sum();
    }
}
