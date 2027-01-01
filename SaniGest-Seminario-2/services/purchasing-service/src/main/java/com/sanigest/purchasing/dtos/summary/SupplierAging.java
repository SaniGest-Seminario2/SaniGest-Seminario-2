package com.sanigest.purchasing.dtos.summary;

import java.util.UUID;

/** A supplier's outstanding balance by aging. {@code supplierName}: as it appears in their documents. */
public record SupplierAging(UUID supplierId, String supplierName, AgingBalances balances) {}
