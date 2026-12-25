package com.sanigest.catalog.enums;

import static com.sanigest.catalog.enums.ProductType.PRODUCT;

/** Unidad de venta y de existencias; cada una corresponde a un solo tipo de artículo. */
public enum ProductUnit {
    UNIT(PRODUCT), BOX(PRODUCT), PACKAGE(PRODUCT), POUND(PRODUCT), KILOGRAM(PRODUCT), LITER(PRODUCT), METER(PRODUCT),
    SERVICE(ProductType.SERVICE), HOUR(ProductType.SERVICE), DAY(ProductType.SERVICE), MONTH(ProductType.SERVICE),
    PROJECT(ProductType.SERVICE);

    private final ProductType type;

    ProductUnit(ProductType type) {
        this.type = type;
    }

    public boolean appliesTo(ProductType type) {
        return this.type == type;
    }
}
