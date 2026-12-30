package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Record of a product or service. Money and quantities are decimal strings (never {@code number}). Optional ones without a
 * value are {@code null}; so are {@code grossMargin} with a price of 0, {@code currentStock}, {@code stockStatus} and
 * {@code stockValue} without stock tracking, and {@code mainSupplierName} if it could not be queried.
 * Without {@code PRODUCTS_COST_READ} so are {@code cost}, {@code grossProfit}, {@code grossMargin} and {@code stockValue}.
 */
public record ProductDetailBody(
    String id,
    long companyId,
    String type,
    String name,
    String sku,
    String category,
    String barcode,
    String unit,
    String description,
    String cost,
    String price,
    String taxRate,
    boolean taxExempt,
    boolean trackInventory,
    String minStock,
    String maxStock,
    String location,
    String mainSupplierId,
    String mainSupplierName,
    String status,
    boolean availableForSale,
    boolean availableForPurchase,
    String finalPrice,
    String grossProfit,
    String grossMargin,
    String currentStock,
    String stockStatus,
    String stockValue,
    String createdBy,
    Instant createdAt,
    Instant updatedAt,
    long version
) {
    /** No prices or costs: an accidental log must not reveal them. */
    @Override
    public String toString() {
        return "ProductDetailBody[id=" + id + ", companyId=" + companyId + "]";
    }
}
