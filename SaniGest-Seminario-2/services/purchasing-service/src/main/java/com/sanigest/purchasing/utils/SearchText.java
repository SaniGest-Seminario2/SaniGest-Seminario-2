package com.sanigest.purchasing.utils;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Clave de búsqueda sin acentos ni mayúsculas ("Café" → "cafe"). Se aplica igual al texto guardado y al buscado, de
 * modo que la búsqueda no depende de extensiones de PostgreSQL como {@code unaccent}.
 */
public final class SearchText {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private SearchText() {}

    public static String key(String value) {
        if (value == null) return "";
        return MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll("")
            .toLowerCase(Locale.ROOT).strip();
    }

    /** Une las partes no vacías, cada una normalizada, separadas por un salto de línea (no aparece en las búsquedas). */
    public static String join(Stream<String> parts) {
        return parts.filter(Objects::nonNull).map(SearchText::key).filter(s -> !s.isEmpty())
            .collect(Collectors.joining("\n"));
    }
}
