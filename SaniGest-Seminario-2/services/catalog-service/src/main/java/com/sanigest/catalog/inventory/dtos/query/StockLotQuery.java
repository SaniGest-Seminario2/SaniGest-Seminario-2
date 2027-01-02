package com.sanigest.catalog.inventory.dtos.query;

import com.sanigest.catalog.dtos.query.ProductQuery;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Page of the lots with units. {@code warehouseId}, {@code productId} and {@code expiresUntil} are {@code null} for all of them.
 *
 * @param text         in the lot, or in the name, the SKU or the barcode of its product
 * @param expiresUntil those that expire on that day or before, also the already expired
 */
public record StockLotQuery(
    @Positive(message = "positiveId")
    long companyId,

    UUID warehouseId,

    UUID productId,

    @NotNull
    @Size(max = 100, message = "maxCharactersExceeded(max=100)")
    String text,

    LocalDate expiresUntil,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = ProductQuery.MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size
) {}
