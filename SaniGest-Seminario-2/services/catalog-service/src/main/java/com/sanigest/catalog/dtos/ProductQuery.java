package com.sanigest.catalog.dtos;

import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.StockStatus;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Consulta del listado. {@code text} y {@code code} vacíos ⇒ sin búsqueda; un filtro {@code null} ⇒ todos. */
public record ProductQuery(
    @Positive(message = "Debe ser un identificador positivo")
    long companyId,

    @Min(value = 0, message = "Debe ser mayor o igual que 0")
    int page,

    @Min(value = 1, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    @Max(value = MAX_SIZE, message = "Debe estar entre 1 y " + ProductQuery.MAX_SIZE)
    int size,

    @NotNull
    @Size(max = MAX_TEXT, message = "No debe superar " + ProductQuery.MAX_TEXT + " caracteres")
    String text,

    /** Código de barras o SKU exacto: lo que envía un lector. */
    @NotNull
    @Size(max = MAX_CODE, message = "No debe superar " + ProductQuery.MAX_CODE + " caracteres")
    String code,

    ProductType type,

    StockStatus stockStatus,

    ProductStatus status,

    @NotNull
    ProductSort sort
) {
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public static final int MAX_TEXT = 100;
    public static final int MAX_CODE = 50;
}
