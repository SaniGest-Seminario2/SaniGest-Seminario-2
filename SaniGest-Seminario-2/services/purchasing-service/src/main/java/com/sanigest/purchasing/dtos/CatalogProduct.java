package com.sanigest.purchasing.dtos;

/** Lo que una línea de compra necesita de un artículo del catálogo: nombre (se guarda) y si es comprable. */
public record CatalogProduct(String name, boolean product, boolean active) {}
