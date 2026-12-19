package com.sanigest.catalog.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Edición de un artículo: reemplaza todos los campos editables. {@code values} son los mismos campos del alta (incluida
 * la empresa) salvo {@code initialStock}, siempre {@code null}; {@code expectedVersion} es la versión que leyó el cliente.
 */
public record UpdateProductCommand(UUID productId, long expectedVersion, CreateProductCommand values) {

    public UpdateProductCommand {
        Objects.requireNonNull(productId, "productId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }
}
