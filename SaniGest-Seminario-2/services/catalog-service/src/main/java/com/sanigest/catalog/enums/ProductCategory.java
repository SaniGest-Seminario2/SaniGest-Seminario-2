package com.sanigest.catalog.enums;

import static com.sanigest.catalog.enums.ProductType.PRODUCT;
import static com.sanigest.catalog.enums.ProductType.SERVICE;

import com.sanigest.catalog.utils.Texts;

import java.util.EnumSet;
import java.util.Set;

/**
 * Categoría del artículo. Lista fija por ahora: cuando exista la administración de categorías por empresa pasará a ser
 * una referencia a esa categoría.
 * <p>
 * {@code label} es el nombre que ve el usuario (es-DO); la búsqueda del listado lo usa para que "consultoria"
 * encuentre {@link #CONSULTING}.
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

    /** Categorías cuyo nombre contiene el texto, sin distinguir mayúsculas ni tildes. Texto vacío ⇒ ninguna. */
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
