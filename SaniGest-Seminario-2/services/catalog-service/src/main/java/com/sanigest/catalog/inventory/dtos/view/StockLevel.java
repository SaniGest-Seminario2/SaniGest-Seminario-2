package com.sanigest.catalog.inventory.dtos.view;

import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductUnit;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Stock of a product in a warehouse.
 *
 * @param reserved set aside by invoices in progress, without the expired ones
 * @param expired of the lots whose date has passed, what is not set aside
 * @param version of the limits and the location; the units do not change it
 */
public record StockLevel(UUID productId, String productName, String sku, ProductUnit unit, ProductTracking tracking, UUID warehouseId,
        BigDecimal onHand, BigDecimal reserved, BigDecimal expired, BigDecimal minStock, BigDecimal maxStock, String location, long version) {

    public BigDecimal available() {
        return onHand.subtract(reserved).subtract(expired).max(BigDecimal.ZERO);
    }

    public StockStatus status() {
        return StockStatus.of(onHand, minStock);
    }
}
