package com.sanigest.catalog.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the catalog needs from the inventory. The rest of the service uses only this package's interface, so that the
 * inventory can become its own service. Both methods run in the caller's transaction.
 */
public interface Inventory {

    /** First movement of a product created with {@code stock} units; nothing if there are none. */
    void productCreated(long companyId, UUID productId, BigDecimal stock, Instant createdAt);

    /** Stock that the product was recorded with; 0 if it had none. */
    BigDecimal openingStock(long companyId, UUID productId);
}
