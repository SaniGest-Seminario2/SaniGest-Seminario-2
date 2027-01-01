package com.sanigest.catalog.inventory.dtos.query;

import com.sanigest.catalog.dtos.query.ProductQuery;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

/** Page of an item's stock history. */
public record StockMovementQuery(
    @Positive(message = "positiveId")
    long companyId,

    @NotNull
    UUID productId,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = ProductQuery.MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size
) {}
