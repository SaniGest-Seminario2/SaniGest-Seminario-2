package com.sanigest.catalog.inventory.dtos.view;

import java.util.UUID;

/**
 * Something done to a transfer. With the same key it is not done twice.
 *
 * @param version the one seen by whoever does it
 */
public record StockTransferAction(long companyId, UUID transferId, UUID idempotencyKey, long version) {}
