package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Row of the list of products and services. See {@link ProductDetailBody}.
 *
 * @param variantCount 0 in an item without variants
 */
public record ProductListItemBody(
    String id,
    String sku,
    String name,
    @AllowedValues(of = ProductType.class) String type,
    @Nullable String categoryId,
    @Nullable String brandId,
    @Nullable String cost,
    String price,
    @Nullable String minStock,
    @Nullable String currentStock,
    @AllowedValues(of = StockStatus.class) @Nullable String stockStatus,
    @AllowedValues(of = ProductStatus.class) String status,
    @Nullable String parentId,
    List<ProductAttributeBody> attributes,
    int variantCount,
    @AllowedValues(of = ProductUnit.class) String unit,
    List<ProductUnitBody> units
) {
    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "ProductListItemBody[id=" + id + ", status=" + status + "]";
    }
}
