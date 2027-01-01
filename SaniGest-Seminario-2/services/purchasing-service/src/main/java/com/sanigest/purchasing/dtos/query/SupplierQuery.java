package com.sanigest.purchasing.dtos.query;

import com.sanigest.purchasing.enums.sort.SupplierSort;
import com.sanigest.purchasing.enums.status.SupplierStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Query of the list. Empty {@code text} ⇒ without a search; {@code status} {@code null} ⇒ all. The text may be a
 * phone number or a document: {@code toString()} does not include it.
 */
public record SupplierQuery(
    @Positive(message = "positiveId")
    long companyId,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + SupplierQuery.MAX_SIZE + ")")
    @Max(value = MAX_SIZE, message = "between(min=1|max=" + SupplierQuery.MAX_SIZE + ")")
    int size,

    @NotNull
    @Size(max = MAX_TEXT, message = "maxCharactersExceeded(max=" + SupplierQuery.MAX_TEXT + ")")
    String text,

    SupplierStatus status,

    @NotNull
    SupplierSort sort
) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_TEXT = 100;

    @Override
    public String toString() {
        return "SupplierQuery[companyId=" + companyId + ", page=" + page + ", size=" + size + ", status=" + status
            + ", sort=" + sort + "]";
    }
}
