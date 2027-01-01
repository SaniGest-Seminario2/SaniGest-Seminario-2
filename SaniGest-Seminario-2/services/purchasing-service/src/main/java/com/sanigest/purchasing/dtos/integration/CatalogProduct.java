package com.sanigest.purchasing.dtos.integration;

import java.util.UUID;

/**
 * What a purchase line needs from a catalog item: name and category (they are stored) and whether it can be purchased.
 *
 * @param byLot      what arrives must say its lot
 * @param serialized what arrives must say a serial number for each unit
 * @param categoryId {@code null} without a category
 * @param hasVariants what is purchased is one of them, never the item itself
 */
public record CatalogProduct(String name, boolean product, boolean active, boolean byLot, boolean serialized,
        UUID categoryId, boolean hasVariants) {

    /** One that can be purchased. */
    public CatalogProduct(String name, boolean product, boolean active, boolean byLot, boolean serialized, UUID categoryId) {
        this(name, product, active, byLot, serialized, categoryId, false);
    }

    public CatalogProduct(String name, boolean product, boolean active, boolean byLot) {
        this(name, product, active, byLot, false, null);
    }

    public CatalogProduct(String name, boolean product, boolean active) {
        this(name, product, active, false);
    }
}
