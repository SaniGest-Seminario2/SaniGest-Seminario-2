package com.sanigest.purchasing.utils;

/** Normalización de textos opcionales que llegan por gRPC, donde "ausente" se representa como cadena vacía. */
public final class Texts {

    private Texts() {}

    /** {@code null} si el valor es nulo o solo espacios; en otro caso, sin espacios en los extremos. */
    public static String blankToNull(String value) {
        if (value == null) return null;
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
