package com.sanigest.gateway.dtos.inventory;

import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * Movement of the stock history. {@code quantity} is signed ({@code "-2.5"} is stock going out): what
 * really moved. {@code missing}: what the document takes out and there was not, to be corrected with a count;
 * {@code documentId} and {@code documentNumber} are {@code null} if it was not caused by a purchase, an
 * invoice or an adjustment. {@code stockAfter} is the total of all the warehouses. {@code reason} and {@code notes} only come in an adjustment.
 * {@code lots} is empty if the product was not controlled by lot.
 */
public record StockMovementBody(
    String id,
    @AllowedValues(of = StockMovementKind.class) String kind,
    String quantity,
    String stockAfter,
    @Nullable String documentId,
    @Nullable String documentNumber,
    Instant occurredAt,
    @AllowedValues(of = StockAdjustmentReason.class) @Nullable String reason,
    @Nullable String notes,
    String warehouseId,
    @Nullable String missing,
    List<StockMovementLotBody> lots
) {}
