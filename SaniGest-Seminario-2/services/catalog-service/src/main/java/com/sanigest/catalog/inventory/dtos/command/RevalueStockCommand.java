package com.sanigest.catalog.inventory.dtos.command;

import java.math.BigDecimal;
import java.util.UUID;

/** @param unitCost what each unit of the product is worth from now on */
public record RevalueStockCommand(long companyId, UUID idempotencyKey, UUID productId, BigDecimal unitCost, String reason) {

    public static final int MAX_REASON = 500;
}
