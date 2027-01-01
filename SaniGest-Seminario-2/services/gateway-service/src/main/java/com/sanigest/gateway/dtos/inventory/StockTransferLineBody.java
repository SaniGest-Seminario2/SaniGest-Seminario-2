package com.sanigest.gateway.dtos.inventory;

import java.util.List;

import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Product of a transfer: {@code quantity} is what is sent, and {@code received}, what has arrived so far. {@code lot}: the one it
 * takes; {@code null}, what expires first. {@code serials}: one for each unit, if the product has serial numbers.
 */
public record StockTransferLineBody(
    String productId,
    String productName,
    String sku,
    @AllowedValues(of = ProductUnit.class) String unit,
    String quantity,
    String received,
    @Nullable String lot,
    List<String> serials,
    List<String> receivedSerials
) {}
