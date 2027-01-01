package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * A serial number. {@code warehouseId} is {@code null} if it is not in stock, or if it is between two warehouses. The purchase is the
 * last one that brought it, {@code null} if it entered with a count. The sale, the customer and {@code warrantyUntil}, the last day
 * covered, are only those of whoever has it now: {@code null} if it is not {@code SOLD}.
 */
public record StockSerialBody(
    String productId,
    String productName,
    String sku,
    String serial,
    @AllowedValues(of = SerialStatus.class) String status,
    @Nullable String warehouseId,
    @Nullable String purchaseId,
    @Nullable String purchaseNumber,
    @Nullable String saleId,
    @Nullable String saleNumber,
    @Nullable String customerId,
    @Nullable String warrantyUntil
) {}
