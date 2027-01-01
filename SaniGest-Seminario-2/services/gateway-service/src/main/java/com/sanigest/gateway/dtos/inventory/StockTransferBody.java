package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.StockTransferStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Transfer between warehouses. {@code closeReason} and {@code adjustmentNumber} say why something is missing and what took it
 * out of the stock. In the list, {@code lines} is empty: {@code lineCount} says how many there are.
 */
public record StockTransferBody(
    String id,
    String number,
    String fromWarehouseId,
    String toWarehouseId,
    @AllowedValues(of = StockTransferStatus.class) String status,
    @Nullable String notes,
    @Nullable String closeReason,
    @Nullable String adjustmentNumber,
    Instant createdAt,
    @Nullable Instant sentAt,
    @Nullable Instant receivedAt,
    long version,
    int lineCount,
    List<StockTransferLineBody> lines
) {}
