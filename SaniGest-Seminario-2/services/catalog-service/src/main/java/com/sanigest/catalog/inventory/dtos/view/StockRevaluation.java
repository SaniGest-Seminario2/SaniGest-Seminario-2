package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Recorded revaluation. The values are of all the units of the product. */
public record StockRevaluation(UUID id, String number, UUID productId, BigDecimal previousUnitCost, BigDecimal unitCost,
        BigDecimal previousValue, BigDecimal value, Instant createdAt) {}
