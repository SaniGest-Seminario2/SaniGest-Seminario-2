package com.sanigest.catalog.inventory.dtos.query;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.inventory.enums.status.SerialStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Page of the serial numbers. {@code warehouseId}, {@code productId} and {@code status} are {@code null} for all of them.
 *
 * @param text in the serial, or in the name, the SKU or the barcode of its product
 */
public record StockSerialQuery(
    @Positive(message = "positiveId")
    long companyId,

    UUID warehouseId,

    UUID productId,

    SerialStatus status,

    @NotNull
    @Size(max = 100, message = "maxCharactersExceeded(max=100)")
    String text,

    @Min(value = 0, message = "atLeast(min=0)")
    int page,

    @Min(value = 1, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    @Max(value = ProductQuery.MAX_SIZE, message = "between(min=1|max=" + ProductQuery.MAX_SIZE + ")")
    int size
) {}
