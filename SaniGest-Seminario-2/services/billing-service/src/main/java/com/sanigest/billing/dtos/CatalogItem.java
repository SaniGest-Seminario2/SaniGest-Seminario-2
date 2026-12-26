package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.ProductType;

import java.math.BigDecimal;

/**
 * Lo que una línea de factura necesita de un artículo del catálogo: nombre y tipo (se guardan), si está activo, sus
 * existencias y su precio de venta. {@code type} es {@code null} si Catalog Service devolvió un tipo desconocido.
 * {@code stock} es {@code null} si el artículo no controla existencias (servicios y productos sin inventario): entonces
 * no se limita. {@code price} es el precio sin ITBIS que usa la factura; {@code null} solo fuera de
 * {@code CatalogProductClient} (que siempre lo informa o falla). {@code unit} es la unidad de medida del catálogo
 * ({@code UNIT}, {@code HOUR}...).
 */
public record CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price,
        String unit) {

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock, BigDecimal price) {
        this(name, type, active, stock, price, null);
    }

    /** Artículo sin control de existencias ni precio. */
    public CatalogItem(String name, ProductType type, boolean active) {
        this(name, type, active, null, null);
    }

    public CatalogItem(String name, ProductType type, boolean active, BigDecimal stock) {
        this(name, type, active, stock, null);
    }
}
