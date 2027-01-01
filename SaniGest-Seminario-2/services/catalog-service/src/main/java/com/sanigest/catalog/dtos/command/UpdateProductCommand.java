package com.sanigest.catalog.dtos.command;

import java.util.Objects;
import java.util.UUID;

/**
 * Edit of an item: it replaces all the editable fields. {@code values} are the same fields as in the creation (including
 * the company) except {@code initialStock} and {@code warehouseId}, always {@code null}; {@code expectedVersion} is the version the client read.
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
