package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.ProductType;

/**
 * Lo que una línea de factura necesita de un artículo del catálogo: nombre y tipo (se guardan) y si está activo.
 * {@code type} es {@code null} si Catalog Service devolvió un tipo desconocido.
 */
public record CatalogItem(String name, ProductType type, boolean active) {}
