package com.sanigest.catalog.inventory.dtos.command;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** What a draft says. No product is repeated and every quantity is greater than zero. */
public record SaveStockTransferCommand(long companyId, UUID fromWarehouseId, UUID toWarehouseId, String notes, List<Line> lines) {

    public static final int MAX_NOTES = 500;
    public static final int MAX_LINES = 200;

    /**
     * @param lot     where all of the quantity comes from; {@code null}: what expires first
     * @param serials one for each unit, if the product has serial numbers
     */
    public record Line(UUID productId, BigDecimal quantity, String lot, List<String> serials) {

        public Line(UUID productId, BigDecimal quantity, String lot) {
            this(productId, quantity, lot, List.of());
        }

        public Line(UUID productId, BigDecimal quantity) {
            this(productId, quantity, null);
        }
    }
}
