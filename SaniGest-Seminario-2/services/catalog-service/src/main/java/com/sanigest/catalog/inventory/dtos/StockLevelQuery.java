package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.enums.StockStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Page of the stock by warehouse. {@code warehouseId}, {@code productId} and {@code status} are {@code null} for all of them.
 * {@code allProducts} adds, with 0 units, the products that have never been in an active warehouse.
 */
public record StockLevelQuery(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    UUID warehouseId,

    UUID productId,

    @NotNull
    @Size(max = 100, message = "No debe superar 100 caracteres")
    String text,

    StockStatus status,

    boolean allProducts,

    @Min(value = 0, message = "Debe ser mayor o igual que 0")
    int page,

    @Min(value = 1, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    @Max(value = ProductQuery.MAX_SIZE, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    int size
) {}
