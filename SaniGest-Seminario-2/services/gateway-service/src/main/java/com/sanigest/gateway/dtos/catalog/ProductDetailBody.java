package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Record of a product or service. Money and quantities are decimal strings (never {@code number}). Optional ones without a
 * value are {@code null}; so are {@code grossMargin} with a price of 0, {@code currentStock}, {@code inTransit},
 * {@code stockStatus} and {@code stockValue} without stock tracking, and {@code mainSupplierName} if it could not be queried.
 * {@code inTransit} is the part of {@code currentStock} that is between two warehouses.
 * Without {@code PRODUCTS_COST_READ} so are {@code cost}, {@code grossProfit}, {@code grossMargin} and {@code stockValue}.
 * {@code parentId}: of a variant. {@code attributes}: empty in an item without variants. One with {@code hasVariants} is neither
 * stocked, sold nor bought: its variants are. {@code units}: besides {@code unit}, from the smallest to the largest.
 */
public record ProductDetailBody(
    String id,
    long companyId,
    @AllowedValues(of = ProductType.class) String type,
    String name,
    String sku,
    @Nullable String categoryId,
    @Nullable String brandId,
    @Nullable String barcode,
    @AllowedValues(of = ProductUnit.class) String unit,
    @Nullable String description,
    @Nullable String cost,
    String price,
    @AllowedValues({"18.00", "16.00", "0.00"}) String taxRate,
    boolean taxExempt,
    boolean trackInventory,
    @AllowedValues(of = ProductTracking.class) String tracking,
    @Nullable Integer warrantyMonths,
    @Nullable String minStock,
    @Nullable String maxStock,
    @Nullable String location,
    @Nullable String mainSupplierId,
    @Nullable String mainSupplierName,
    @AllowedValues(of = ProductStatus.class) String status,
    boolean availableForSale,
    boolean availableForPurchase,
    String finalPrice,
    @Nullable String grossProfit,
    @Nullable String grossMargin,
    @Nullable String currentStock,
    @Nullable String inTransit,
    @AllowedValues(of = StockStatus.class) @Nullable String stockStatus,
    @Nullable String stockValue,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    long version,
    @Nullable String parentId,
    List<ProductAttributeBody> attributes,
    boolean hasVariants,
    List<ProductUnitBody> units
) {
    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "ProductDetailBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
