package com.sanigest.purchasing.enums;

import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Categoría principal del proveedor. Lista fija por ahora: cuando exista la administración de categorías por empresa
 * pasará a ser una referencia a esa categoría.
 * <p>
 * {@code label} es el nombre que ve el usuario (es-DO); la búsqueda del listado lo usa para que "mantenimiento"
 * encuentre {@link #MAINTENANCE}.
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

    /** Categorías cuyo nombre contiene el texto, sin distinguir mayúsculas ni tildes. Texto vacío ⇒ ninguna. */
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
