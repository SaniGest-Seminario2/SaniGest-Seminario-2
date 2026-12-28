package com.sanigest.catalog.dtos;

import com.sanigest.catalog.enums.StockAdjustmentReason;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Corrección de existencias. {@code notes} es {@code null} si no tiene. */
public record AdjustStockCommand(long companyId, UUID idempotencyKey, StockAdjustmentReason reason, String notes,
        List<Line> lines) {

    public static final int MAX_LINES = 200;
    public static final int MAX_NOTES = 500;

    /**
     * @param expected existencias que vio quien contó
     * @param counted  las que hay
     */
    public record Line(UUID productId, BigDecimal expected, BigDecimal counted) {}

    public AdjustStockCommand {
        lines = List.copyOf(lines);
    }
}
