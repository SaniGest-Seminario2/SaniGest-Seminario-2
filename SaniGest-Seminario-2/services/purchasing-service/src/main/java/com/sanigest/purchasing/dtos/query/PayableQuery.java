package com.sanigest.purchasing.dtos.query;

import com.sanigest.purchasing.enums.filter.PayableAging;
import com.sanigest.purchasing.enums.filter.PayableStatusFilter;
import com.sanigest.purchasing.enums.sort.PayableSort;
import com.sanigest.purchasing.enums.type.PurchaseType;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Filters of the accounts payable list. {@code from}/{@code to} are on the due date. {@code today} is the business date
 * used to calculate overdue ones and aging (the same one to filter, add up and show). {@code visibleTypes} are the types
 * the user can read (the facade decides it); {@code type}, the filter they chose. {@code text} is not logged.
 */
public record PayableQuery(
    long companyId,
    int page,
    int size,
    String text,
    PayableStatusFilter status,
    PayableAging aging,
    PurchaseType type,
    UUID supplierId,
    LocalDate from,
    LocalDate to,
    boolean includePaid,
    PayableSort sort,
    LocalDate today,
    Set<PurchaseType> visibleTypes
) {

    public PayableQuery {
        text = text == null ? "" : text;
        sort = sort == null ? PayableSort.DUE_DATE_ASC : sort;
        Objects.requireNonNull(today, "today");
        visibleTypes = visibleTypes == null || visibleTypes.isEmpty()
            ? EnumSet.allOf(PurchaseType.class) : EnumSet.copyOf(visibleTypes);
    }

    public PayableQuery withVisibleTypes(Set<PurchaseType> types) {
        return new PayableQuery(companyId, page, size, text, status, aging, type, supplierId, from, to, includePaid,
            sort, today, types);
    }

    @Override
    public String toString() {
        return "PayableQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", aging=" + aging + ", type=" + type + ", from=" + from + ", to=" + to + ", includePaid=" + includePaid
            + ", sort=" + sort + "]";
    }
}
