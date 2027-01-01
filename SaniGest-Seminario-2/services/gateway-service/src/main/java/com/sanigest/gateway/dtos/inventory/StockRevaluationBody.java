package com.sanigest.gateway.dtos.inventory;

import java.time.Instant;

/** Recorded revaluation. The values are of all the units of the product. */
public record StockRevaluationBody(String id, String number, String productId, String previousUnitCost, String unitCost,
        String previousValue, String value, Instant createdAt) {}
