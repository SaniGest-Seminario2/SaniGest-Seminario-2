package com.sanigest.catalog.inventory;

import java.math.BigDecimal;
import java.util.UUID;

/** Stock data of a product's record. They belong to the default warehouse. Each one can be {@code null}. */
public record StockSettings(long companyId, UUID productId, BigDecimal minStock, BigDecimal maxStock, String location) {}
