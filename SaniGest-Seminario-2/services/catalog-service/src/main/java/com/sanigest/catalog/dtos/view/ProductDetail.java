package com.sanigest.catalog.dtos.view;

import com.sanigest.catalog.entity.Product;

import java.util.Objects;

/**
 * An item's record. {@code mainSupplierName} comes from Purchasing Service: {@code null} if it has no supplier or if
 * it could not be queried (for example, a role without {@code SUPPLIERS_READ}).
 * {@code parentName}: {@code null} if it is not a variant.
 * <p>
 * {@code costVisible}: whether the user has {@code PRODUCTS_COST_READ}. Without it the response goes without cost,
 * profit, margin or stock value.
 */
public record ProductDetail(Product product, String mainSupplierName, String parentName, boolean costVisible) {

    public ProductDetail {
        Objects.requireNonNull(product, "product");
    }
}
