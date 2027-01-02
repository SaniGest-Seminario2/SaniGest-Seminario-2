package com.sanigest.catalog.enums.type;

import static com.sanigest.catalog.enums.type.ProductType.PRODUCT;

/** Sale and stock unit; each one corresponds to a single item type. */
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
