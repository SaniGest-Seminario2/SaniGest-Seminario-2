package com.sanigest.purchasing.dtos;

/**
 * What a purchase line needs from a catalog item: name (it is stored) and whether it can be purchased.
 *
 * @param byLot what arrives must say its lot
 */
public record CatalogProduct(String name, boolean product, boolean active, boolean byLot) {

    public CatalogProduct(String name, boolean product, boolean active) {
        this(name, product, active, false);
    }
}
