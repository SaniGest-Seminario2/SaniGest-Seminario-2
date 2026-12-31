package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.dtos.ProductQuery;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

/** Page of an item's stock history. */
public record StockMovementQuery(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @NotNull
    UUID productId,

    @Min(value = 0, message = "Debe ser mayor o igual que 0")
    int page,

    @Min(value = 1, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    @Max(value = ProductQuery.MAX_SIZE, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    int size
) {}
