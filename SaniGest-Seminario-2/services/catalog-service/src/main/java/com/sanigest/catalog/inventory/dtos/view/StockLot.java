package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.enums.type.ProductUnit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** A lot of a product in a warehouse, in the list. {@code expired} is by the date of the company. */
public record StockLot(UUID productId, String productName, String sku, ProductUnit unit, UUID warehouseId, LotStock stock,
        boolean expired) {

    /** What can be sold. */
    public BigDecimal available() {
        return expired ? BigDecimal.ZERO : stock.free();
    }

    public static StockLot of(UUID productId, String productName, String sku, ProductUnit unit, UUID warehouseId, LotStock stock,
            LocalDate today) {
        return new StockLot(productId, productName, sku, unit, warehouseId, stock, stock.expired(today));
    }
}
