package com.sanigest.catalog.dtos.query;

import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductType;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** List query. Empty {@code text} and {@code code} ⇒ no search; a {@code null} filter ⇒ all. */
public record ProductQuery(
    @Positive(message = "positiveId")
    long companyId,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size,

    @NotNull
    @Size(max = MAX_TEXT, message = "maxCharactersExceeded(max=" + ProductQuery.MAX_TEXT + ")")
    String text,

    /** Exact barcode or SKU: what a scanner sends. */
    @NotNull
    @Size(max = MAX_CODE, message = "maxCharactersExceeded(max=" + ProductQuery.MAX_CODE + ")")
    String code,

    ProductType type,

    StockStatus stockStatus,

    ProductStatus status,

    @NotNull
    ProductSort sort,

    /** Only what has stock worth nothing. */
    boolean withoutCost
) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_TEXT = 100;
    public static final int MAX_CODE = 50;
}
