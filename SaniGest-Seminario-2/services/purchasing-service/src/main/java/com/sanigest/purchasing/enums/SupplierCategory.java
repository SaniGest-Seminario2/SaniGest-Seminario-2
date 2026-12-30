package com.sanigest.purchasing.enums;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * The supplier's main category. Fixed list for now: when per-company category administration exists it will become a
 * reference to that category.
 * <p>
 * {@code label} is the name the user sees (es-DO); the list's search uses it so that "mantenimiento" finds
 * {@link #MAINTENANCE}.
 */
public enum SupplierCategory {
    MATERIALS_AND_SUPPLIES("Materiales y suministros"),
    TECHNOLOGY_EQUIPMENT("Equipos tecnológicos"),
    MERCHANDISE("Mercancías"),
    FOOD_AND_BEVERAGES("Alimentos y bebidas"),
    MAINTENANCE("Mantenimiento"),
    PROFESSIONAL_SERVICES("Servicios profesionales"),
    OTHER("Otros");

    private final String label;

    SupplierCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Categories whose name contains the text, ignoring case and accents. Empty text ⇒ none. */
    public static Set<SupplierCategory> matching(String text) {
        String needle = fold(text);
        var result = EnumSet.noneOf(SupplierCategory.class);
        if (needle.isEmpty()) return result;
        for (var category : values()) {
            if (fold(category.label).contains(needle)) result.add(category);
        }
        return result;
    }

    private static String fold(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
