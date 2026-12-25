package com.sanigest.catalog.enums;

/** Tipo de artículo: decide las categorías, las unidades y si admite inventario. No cambia tras el alta. */
public enum ProductType {
    PRODUCT("PRO"), SERVICE("SER");

    private final String skuPrefix;

    ProductType(String skuPrefix) {
        this.skuPrefix = skuPrefix;
    }

    /** SKU generado: {@code PRO-007}, {@code SER-008}. */
    public String sku(long number) {
        return "%s-%03d".formatted(skuPrefix, number);
    }
}
