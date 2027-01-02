package com.sanigest.purchasing.enums.category;

import com.sanigest.validation.utils.text.LanguageTexts;

import java.util.Set;

/**
 * The supplier's main category. Fixed list for now: when per-company category administration exists it will become a
 * reference to that category.
 */
public enum SupplierCategory {
    MATERIALS_AND_SUPPLIES,
    TECHNOLOGY_EQUIPMENT,
    MERCHANDISE,
    FOOD_AND_BEVERAGES,
    MAINTENANCE,
    PROFESSIONAL_SERVICES,
    OTHER;

    private static final LanguageTexts TEXTS = LanguageTexts.load("suppliers");

    /** Categories whose name in any language contains the text ("mantenimiento" and "maintenance" find the same one). */
    public static Set<SupplierCategory> matching(String text) {
        return TEXTS.findMatching(SupplierCategory.class, "category_", text);
    }
}
