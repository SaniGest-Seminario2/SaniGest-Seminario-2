package com.sanigest.purchasing.dtos.query;

import com.sanigest.purchasing.enums.filter.PurchaseListStatus;
import com.sanigest.purchasing.enums.sort.PurchaseSort;
import com.sanigest.purchasing.enums.type.PurchaseType;

import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

/**
 * Filters of the list. {@code visibleTypes} are the types the user can read (the facade decides it according to
 * their permissions); {@code type}, the filter they chose. {@code text} already comes without leading or trailing
 * spaces.
 */
public record PurchaseQuery(
    long companyId,
    int page,
    int size,
    String text,
    PurchaseType type,
    PurchaseListStatus status,
    LocalDate from,
    LocalDate to,
    PurchaseSort sort,
    Set<PurchaseType> visibleTypes
) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_PAGE = 10_000;
    public static final int MAX_TEXT = 100;

    public PurchaseQuery {
        text = text == null ? "" : text;
        visibleTypes = visibleTypes == null || visibleTypes.isEmpty()
            ? EnumSet.allOf(PurchaseType.class) : EnumSet.copyOf(visibleTypes);
    }

    public PurchaseQuery withVisibleTypes(Set<PurchaseType> types) {
        return new PurchaseQuery(companyId, page, size, text, type, status, from, to, sort, types);
    }
}
