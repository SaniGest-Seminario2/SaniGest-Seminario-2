package com.sanigest.catalog.inventory.dtos;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * @param warehouseId {@code null}: the default one
 * @param quantities positive quantity set aside of each product
 */
public record StockReservation(long companyId, UUID warehouseId, UUID id, Map<UUID, BigDecimal> quantities) {

    public static final int MAX_LINES = 200;

    public StockReservation {
        quantities = Map.copyOf(quantities);
    }
}
