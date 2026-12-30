package com.sanigest.catalog.enums;

import static com.sanigest.catalog.enums.ProductType.PRODUCT;
import static com.sanigest.catalog.enums.ProductType.SERVICE;

import com.sanigest.catalog.utils.Texts;

import java.util.EnumSet;
import java.util.Set;

/**
 * Item category. A fixed list for now: once categories can be managed per company it will become a reference to that
 * category.
 * <p>
 * {@code label} is the name the user sees (es-DO); the list's search uses it so that "consultoria" finds
 * {@link #CONSULTING}.
 */
public enum ProductCategory {
    OFFICE_SUPPLIES("Materiales de oficina", PRODUCT),
    TECHNOLOGY("Tecnología", PRODUCT),
    MERCHANDISE("Mercancías", PRODUCT),
    FOOD_AND_BEVERAGES("Alimentos y bebidas", PRODUCT),
    CONSULTING("Consultoría", SERVICE),
    MAINTENANCE("Mantenimiento", SERVICE),
    PROFESSIONAL_SERVICES("Servicios profesionales", SERVICE),
    OTHER("Otros", PRODUCT, SERVICE);

    private final String label;
    private final Set<ProductType> types;

    ProductCategory(String label, ProductType... types) {
        this.label = label;
        this.types = Set.of(types);
    }

    public boolean appliesTo(ProductType type) {
        return types.contains(type);
    }

    /** Categories whose name contains the text, ignoring case and accents. Empty text ⇒ none. */
    public static Set<ProductCategory> matching(String text) {
        String needle = Texts.fold(text);
        var result = EnumSet.noneOf(ProductCategory.class);
        if (needle.isEmpty()) return result;
        for (var category : values()) {
            if (Texts.fold(category.label).contains(needle)) result.add(category);
        }
        return result;
    }
}
