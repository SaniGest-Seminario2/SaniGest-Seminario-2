package com.sanigest.gateway.dtos.inventory;

import java.time.Instant;

/** Recorded adjustment. {@code changedProducts}: the ones that had another quantity, out of the {@code countedProducts}. */
public record StockAdjustmentBody(String id, String number, int countedProducts, int changedProducts, Instant createdAt) {}
