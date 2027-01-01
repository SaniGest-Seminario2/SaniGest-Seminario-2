package com.sanigest.purchasing.dtos.integration;

/**
 * What a purchase line needs from a catalog item: name (it is stored) and whether it can be purchased.
 *
 * @param byLot      what arrives must say its lot
 * @param serialized what arrives must say a serial number for each unit
 */
public record CatalogProduct(String name, boolean product, boolean active, boolean byLot, boolean serialized) {

    public CatalogProduct(String name, boolean product, boolean active, boolean byLot) {
        this(name, product, active, byLot, false);
    }

    public CatalogProduct(String name, boolean product, boolean active) {
        this(name, product, active, false);
    }
}
