package com.sanigest.purchasing.utils.text;

import java.util.Locale;

/** Canonical form of an email for storing and comparing it (strip + lowercase with {@link Locale#ROOT}). */
public final class EmailNormalizer {

    private EmailNormalizer() {}

    public static String toCanonical(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }
}
