package com.sanigest.catalog.dtos.view;

import com.sanigest.catalog.entity.Product;

/**
 * An item of the list.
 *
 * @param variantCount 0 if it is not a parent
 * @param costVisible  whether the user has {@code PRODUCTS_COST_READ}
 */
public record ProductListRow(Product product, int variantCount, boolean costVisible) {}
