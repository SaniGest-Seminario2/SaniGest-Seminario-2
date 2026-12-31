package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * History movement.
 *
 * @param stockAfter the product's total, in all its warehouses
 * @param quantity signed, the document's: one going out that exceeds the stock keeps it in full and leaves
 * {@code stockAfter} at 0
 * @param documentId {@code null} if it was not caused by a purchase, an invoice or an adjustment
 * @param reason reason for the adjustment; {@code null} in the other movements, same as {@code notes}
 */
public record StockMovement(long id, UUID warehouseId, StockMovementKind kind, BigDecimal quantity, BigDecimal stockAfter,
        UUID documentId, String documentNumber, Instant occurredAt, StockAdjustmentReason reason,
        String notes) {}
