package com.sanigest.catalog.utils;

import java.text.Normalizer;
import java.util.Locale;

/** Normalización de textos. Los opcionales llegan por gRPC, donde "ausente" se representa como cadena vacía. */
public final class Texts {

    private Texts() {}

    /** {@code null} si el valor es nulo o solo espacios; en otro caso, sin espacios en los extremos. */
    public static String blankToNull(String value) {
        if (value == null) return null;
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** Forma para comparar sin distinguir mayúsculas ni tildes. */
    public static String fold(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
