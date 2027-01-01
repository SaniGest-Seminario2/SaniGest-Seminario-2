package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * @param warehouseId {@code null}: the default one
 * @param quantities positive quantity set aside of each product
 * @param lots       those the invoice chose, without repeats and within the quantity of their product
 */
public record StockReservation(long companyId, UUID warehouseId, UUID id, Map<UUID, BigDecimal> quantities,
        Map<UUID, List<LotQuantity>> lots) {

    public static final int MAX_LINES = 200;

    public StockReservation {
        quantities = Map.copyOf(quantities);
        lots = Map.copyOf(lots);
    }

    public StockReservation(long companyId, UUID warehouseId, UUID id, Map<UUID, BigDecimal> quantities) {
        this(companyId, warehouseId, id, quantities, Map.of());
    }

    public List<LotQuantity> lotsOf(UUID productId) {
        return lots.getOrDefault(productId, List.of());
    }
}
