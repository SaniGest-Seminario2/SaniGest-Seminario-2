package com.sanigest.catalog.inventory.dtos.command;

import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Stock correction in a warehouse. {@code notes} is {@code null} if there are none; {@code warehouseId}, in the default one. */
public record AdjustStockCommand(long companyId, UUID warehouseId, UUID idempotencyKey, StockAdjustmentReason reason, String notes,
        List<Line> lines) {

    public static final int MAX_LINES = 200;
    public static final int MAX_NOTES = 500;

    /**
     * @param lot       the one counted, if the product is controlled by lot; {@link LotQuantity#NONE} for the units without one
     * @param expiresOn new expiry date of the lot; {@code null}: the one it has
     * @param expected  stock seen by whoever counted; by lot, that of the lot
     * @param counted   what there is
     */
    public record Line(UUID productId, String lot, LocalDate expiresOn, BigDecimal expected, BigDecimal counted) {

        /** Of a product that is not controlled by lot. */
        public Line(UUID productId, BigDecimal expected, BigDecimal counted) {
            this(productId, LotQuantity.NONE, null, expected, counted);
        }
    }

    public AdjustStockCommand {
        lines = List.copyOf(lines);
    }
}
