package com.sanigest.catalog.dtos;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/** @param quantities cantidad positiva que se aparta de cada producto */
public record StockReservation(long companyId, UUID id, Map<UUID, BigDecimal> quantities) {

    public static final int MAX_LINES = 200;

    public StockReservation {
        quantities = Map.copyOf(quantities);
    }
}
