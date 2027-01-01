package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Units of a lot in a warehouse. {@code lot} is {@code null} for those that entered without one. {@code expiresOn} is the last day
 * on which it can be sold; {@code null} if it does not expire. {@code available} is {@code onHand} minus {@code reserved}, and 0 if
 * it expired.
 */
public record StockLotBody(
    String productId,
    String productName,
    String sku,
    @AllowedValues(of = ProductUnit.class) String unit,
    String warehouseId,
    @Nullable String lot,
    @Nullable String expiresOn,
    String onHand,
    String reserved,
    String available,
    boolean expired
) {}
