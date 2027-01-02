package com.sanigest.catalog.enums.category;

import com.sanigest.catalog.enums.type.CategoryKind;
import com.sanigest.validation.utils.text.LanguageTexts;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.UUID;

/**
 * Categories every company starts with. They are rows like the company's own, which can rename or deactivate them; the code
 * only gives their name in each language while the company does not choose one. The codes are stored: they are not renamed.
 */
public enum SystemCategory {
    OFFICE_SUPPLIES(CategoryKind.PRODUCT),
    TECHNOLOGY(CategoryKind.PRODUCT),
    MERCHANDISE(CategoryKind.PRODUCT),
    FOOD_AND_BEVERAGES(CategoryKind.PRODUCT),
    CONSULTING(CategoryKind.SERVICE),
    MAINTENANCE(CategoryKind.SERVICE),
    PROFESSIONAL_SERVICES(CategoryKind.SERVICE),
    OTHER(CategoryKind.BOTH);

    private static final LanguageTexts TEXTS = LanguageTexts.load("products");

    private final CategoryKind kind;

    SystemCategory(CategoryKind kind) {
        this.kind = kind;
    }

    public CategoryKind kind() {
        return kind;
    }

    /** Always the same one for a company, so that two simultaneous first uses add the same row. */
    public UUID idFor(long companyId) {
        return UUID.nameUUIDFromBytes(("product-category:" + companyId + ":" + name()).getBytes(StandardCharsets.UTF_8));
    }

    /** In every language: "Tecnología" and "Technology" are the same category. */
    public Collection<String> names() {
        return TEXTS.everyLanguage("category_" + name());
    }
}
