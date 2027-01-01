package com.sanigest.catalog.inventory.dtos.query;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

/** @param status {@code null}: all of them */
public record StockTransferQuery(
    @Positive(message = "positiveId")
    long companyId,

    StockTransferStatus status,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = ProductQuery.MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size
) {}
