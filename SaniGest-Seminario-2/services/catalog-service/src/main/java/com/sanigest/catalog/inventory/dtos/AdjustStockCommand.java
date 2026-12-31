package com.sanigest.catalog.inventory.dtos;

import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Stock correction in a warehouse. {@code notes} is {@code null} if there are none; {@code warehouseId}, in the default one. */
public record AdjustStockCommand(long companyId, UUID warehouseId, UUID idempotencyKey, StockAdjustmentReason reason, String notes,
        List<Line> lines) {

    public static final int MAX_LINES = 200;
    public static final int MAX_NOTES = 500;

    /**
     * @param expected stock seen by whoever counted
     * @param counted  what there is
     */
    public record Line(UUID productId, BigDecimal expected, BigDecimal counted) {}

    public AdjustStockCommand {
        lines = List.copyOf(lines);
    }
}
