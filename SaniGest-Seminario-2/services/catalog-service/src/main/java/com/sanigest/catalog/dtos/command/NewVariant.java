package com.sanigest.catalog.dtos.command;

import java.math.BigDecimal;
import java.util.List;

/**
 * A variant to create. What is {@code null} is taken from the parent, except the SKU, which is generated.
 *
 * @param values one per attribute of the parent, in the same order
 */
public record NewVariant(List<String> values, String sku, String barcode, BigDecimal cost, BigDecimal price, BigDecimal initialStock) {

    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "NewVariant[sku=" + sku + "]";
    }
}
