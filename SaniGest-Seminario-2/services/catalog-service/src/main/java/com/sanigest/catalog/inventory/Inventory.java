package com.sanigest.catalog.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * What the catalog needs from the inventory. The rest of the service uses only this package's interface, so that the
 * inventory can become its own service. Every method runs in the caller's transaction, with the product already saved.
 */
public interface Inventory {

    /**
     * A new product that tracks stock: its {@code stock} units enter the warehouse, as its first movement, and the
     * record's limits and location are those of that warehouse.
     *
     * @param warehouseId {@code null}: the default one
     * @throws com.sanigest.errors.exceptions.ServiceException INVALID_ARGUMENT in {@code warehouseId} if it is not the company's or is
     * inactive
     */
    void productCreated(StockSettings settings, UUID warehouseId, BigDecimal stock, Instant createdAt);

    /**
     * The record of a product that tracks stock was saved. If it did not track it before, it starts at 0. With a single
     * warehouse, the record's limits and location are also the warehouse's. With several, each warehouse keeps its own
     * and the record's are those of the product's total.
     */
    void settingsChanged(StockSettings settings);

    /** The product no longer tracks stock. Only without units in any warehouse. */
    void trackingStopped(long companyId, UUID productId);

    /** Its units are now told apart in another way, by lot or not. Only without units in any warehouse. */
    void trackingChanged(UUID productId);

    /** It has moved some time, or a transfer mentions it, whether or not it has units now. */
    boolean hasHistory(long companyId, UUID productId);

    /** Stock that the product was recorded with; 0 if it had none. */
    BigDecimal openingStock(long companyId, UUID productId);
}
