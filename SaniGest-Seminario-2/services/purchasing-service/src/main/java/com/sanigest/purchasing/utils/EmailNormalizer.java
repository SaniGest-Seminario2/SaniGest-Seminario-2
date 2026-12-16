package com.sanigest.purchasing.utils;

import java.util.Locale;

/** Forma canónica de un correo para guardarlo y compararlo (strip + minúsculas con {@link Locale#ROOT}). */
public final class EmailNormalizer {

    private EmailNormalizer() {}

    public static String canonical(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }
}
