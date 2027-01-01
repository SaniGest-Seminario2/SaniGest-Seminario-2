package com.sanigest.catalog.enums.type;

/** What a category classifies. */
public enum CategoryKind {
    PRODUCT, SERVICE, BOTH;

    public boolean accepts(ProductType type) {
        return this == BOTH || name().equals(type.name());
    }

    /** Whether a subcategory of {@code child} fits in a category of this kind. */
    public boolean contains(CategoryKind child) {
        return this == BOTH || this == child;
    }
}
