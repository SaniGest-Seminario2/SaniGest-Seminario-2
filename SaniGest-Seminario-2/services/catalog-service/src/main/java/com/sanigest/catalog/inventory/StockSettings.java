package com.sanigest.catalog.inventory;

import java.math.BigDecimal;
import java.util.UUID;

/** Limits and location of a product, in its record or in a warehouse. Each one can be {@code null}. */
public record StockSettings(long companyId, UUID productId, BigDecimal minStock, BigDecimal maxStock, String location) {}
