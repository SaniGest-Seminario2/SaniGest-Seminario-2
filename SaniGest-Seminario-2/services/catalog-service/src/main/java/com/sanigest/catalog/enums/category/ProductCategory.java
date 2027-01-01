package com.sanigest.catalog.enums.category;

import static com.sanigest.catalog.enums.type.ProductType.PRODUCT;
import static com.sanigest.catalog.enums.type.ProductType.SERVICE;

import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.validation.utils.text.LanguageTexts;

import java.util.Set;

/**
 * Item category. A fixed list for now: once categories can be managed per company it will become a reference to that
 * category.
 */
public enum ProductCategory {
    OFFICE_SUPPLIES(PRODUCT),
    TECHNOLOGY(PRODUCT),
    MERCHANDISE(PRODUCT),
    FOOD_AND_BEVERAGES(PRODUCT),
    CONSULTING(SERVICE),
    MAINTENANCE(SERVICE),
    PROFESSIONAL_SERVICES(SERVICE),
    OTHER(PRODUCT, SERVICE);

    private static final LanguageTexts TEXTS = LanguageTexts.load("products");

    private final Set<ProductType> types;

    ProductCategory(ProductType... types) {
        this.types = Set.of(types);
    }

    public boolean appliesTo(ProductType type) {
        return types.contains(type);
    }

    /** Categories whose name in any language contains the text ("consultoria" and "consulting" find the same one). */
    public static Set<ProductCategory> matching(String text) {
        return TEXTS.findMatching(ProductCategory.class, "category_", text);
    }
}
