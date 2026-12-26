package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.VoidType;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/** El 608 de un mes: números tradicionales anulados en él. {@code taxId} como en {@link Report607}. */
public record Report608(YearMonth month, String taxId, List<Range> ranges) {

    /** @param type {@code null} en las anteriores a pedirlo: no van en el archivo */
    public record Range(UUID id, String series, long from, long to, LocalDate voidedOn, VoidType type, String reason) {

        public long count() {
            return to - from + 1;
        }
    }

    /** Los que admite el archivo. */
    public List<Range> valid() {
        return ranges.stream().filter(r -> r.type() != null).toList();
    }

    /** Líneas del archivo: una por número. */
    public long records() {
        return valid().stream().mapToLong(Range::count).sum();
    }
}
