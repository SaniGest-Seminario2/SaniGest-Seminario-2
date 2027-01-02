package com.sanigest.billing.dtos.query;

import com.sanigest.billing.enums.filter.ReceivableAging;
import com.sanigest.billing.enums.filter.ReceivableStatusFilter;
import com.sanigest.billing.enums.sort.ReceivableSort;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Filters of the receivables list. {@code from}/{@code to} are on the due date. {@code today} is the business date used
 * to calculate overdue ones and aging (the same one for filtering, adding up and showing). {@code text} is not logged.
 */
public record ReceivableQuery(
    long companyId,
    int page,
    int size,
    String text,
    ReceivableStatusFilter status,
    ReceivableAging aging,
    UUID customerId,
    LocalDate from,
    LocalDate to,
    boolean includePaid,
    ReceivableSort sort,
    LocalDate today
) {

    public ReceivableQuery {
        text = text == null ? "" : text;
        sort = sort == null ? ReceivableSort.DUE_DATE_ASC : sort;
        Objects.requireNonNull(today, "today");
    }

    @Override
    public String toString() {
        return "ReceivableQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", aging=" + aging + ", from=" + from + ", to=" + to + ", includePaid=" + includePaid + ", sort=" + sort
            + "]";
    }
}
