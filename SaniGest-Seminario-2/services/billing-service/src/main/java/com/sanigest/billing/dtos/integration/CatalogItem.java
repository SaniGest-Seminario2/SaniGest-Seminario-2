package com.sanigest.billing.dtos.integration;

import com.sanigest.billing.enums.type.ProductType;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * What an invoice line needs from a catalog item: name and type (they are stored), whether it is active, its stock and
 * its sale price. {@code type} is {@code null} if Catalog Service returned an unknown type. {@code stock} is
 * {@code null} if the item does not track stock (services and products without inventory): then it is not limited.
 * {@code price} is the price without ITBIS that the invoice uses; {@code null} only outside
 * {@code CatalogProductClient} (which always provides it or fails). {@code unit} is the catalog's unit of measure
 * ({@code UNIT}, {@code HOUR}...). {@code byLot}: a line can say its lot, and it cannot be sold without having it. {@code serialized}:
 * the same, with a serial number for each unit. {@code categoryId}: {@code null} without a category. {@code parentId} and {@code parentName}:
 * the item it is a variant of; {@code null} if it is not one. {@code hasVariants}: what is sold is one of them, never the item itself.
 * {@code otherUnits}: the other units it is sold in, with how many of {@code unit} each one holds.
 */
public record CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price,
        String unit, boolean byLot, boolean serialized, UUID categoryId, UUID parentId, String parentName, boolean hasVariants,
        Map<String, BigDecimal> otherUnits) {

    /** Only sold in its own unit. */
    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price, String unit, boolean byLot,
            boolean serialized, UUID categoryId, UUID parentId, String parentName, boolean hasVariants) {
        this(name, type, active, stock, price, unit, byLot, serialized, categoryId, parentId, parentName, hasVariants, Map.of());
    }

    /** One that can be sold. */
    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price, String unit, boolean byLot,
            boolean serialized, UUID categoryId) {
        this(name, type, active, stock, price, unit, byLot, serialized, categoryId, null, null, false);
    }

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price, String unit, boolean byLot) {
        this(name, type, active, stock, price, unit, byLot, false, null);
    }

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price, String unit) {
        this(name, type, active, stock, price, unit, false);
    }

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price) {
        this(name, type, active, stock, price, null);
    }

    /** Item without stock tracking or price. */
    public CatalogItem(String name, ProductType type, boolean active) {
        this(name, type, active, null, null);
    }

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock) {
        this(name, type, active, stock, null);
    }
}
