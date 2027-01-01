package com.sanigest.catalog.enums.type;

/** Item type: it decides the categories, the units and whether it accepts inventory. It does not change after creation. */
public enum ProductType {
    PRODUCT("PRO"), SERVICE("SER");

    private final String skuPrefix;

    ProductType(String skuPrefix) {
        this.skuPrefix = skuPrefix;
    }

    /** Generated SKU: {@code PRO-007}, {@code SER-008}. */
    public String sku(long number) {
        return "%s-%03d".formatted(skuPrefix, number);
    }
}
