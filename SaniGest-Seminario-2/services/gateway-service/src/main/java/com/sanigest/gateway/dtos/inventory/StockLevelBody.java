package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Stock of a product in a warehouse. {@code available} is {@code onHand} minus what invoices in progress have set aside and what
 * {@code expired}.
 * {@code version} is that of the limits and the location: the stock does not change it.
 */
public record StockLevelBody(
    String productId,
    String productName,
    String sku,
    @AllowedValues(of = ProductUnit.class) String unit,
    @AllowedValues(of = ProductTracking.class) String tracking,
    String warehouseId,
    String onHand,
    String reserved,
    String expired,
    String available,
    @Nullable String minStock,
    @Nullable String maxStock,
    @Nullable String location,
    @AllowedValues(of = StockStatus.class) String stockStatus,
    long version
) {}
