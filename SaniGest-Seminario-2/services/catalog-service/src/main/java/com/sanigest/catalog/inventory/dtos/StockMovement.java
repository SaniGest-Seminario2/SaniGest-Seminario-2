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
 * @param quantity signed: what really moved. Zero if only the value changed, or if none of what goes out was there
 * @param missing what the document takes out and there was not, to be corrected with a count; {@code null} if nothing is missing
 * @param documentId {@code null} if it was not caused by a purchase, an invoice or an adjustment
 * @param reason reason for the adjustment; {@code null} in the other movements, same as {@code notes}
 */
public record StockMovement(long id, UUID warehouseId, StockMovementKind kind, BigDecimal quantity, BigDecimal stockAfter,
        UUID documentId, String documentNumber, Instant occurredAt, StockAdjustmentReason reason,
        String notes, BigDecimal missing) {}
