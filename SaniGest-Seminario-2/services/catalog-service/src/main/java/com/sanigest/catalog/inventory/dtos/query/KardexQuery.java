package com.sanigest.catalog.inventory.dtos.query;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Page of a product's Kardex.
 *
 * @param warehouseId {@code null}: all of them
 * @param from        included; {@code null}: from the beginning
 * @param to          included; {@code null}: to the end
 * @param kind        {@code null}: all of them. It only hides rows: the balances count every movement
 */
public record KardexQuery(
    @Positive(message = "positiveId")
    long companyId,

    @NotNull
    UUID productId,

    UUID warehouseId,

    LocalDate from,

    LocalDate to,

    StockMovementKind kind,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = ProductQuery.MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size
) {}
