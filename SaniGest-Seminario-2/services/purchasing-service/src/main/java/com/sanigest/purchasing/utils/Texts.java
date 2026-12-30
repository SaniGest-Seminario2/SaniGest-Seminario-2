package com.sanigest.purchasing.utils;

/** Normalization of optional texts that arrive over gRPC, where "absent" is represented as an empty string. */
public final class Texts {

    private Texts() {}

    /** {@code null} if the value is null or only spaces; otherwise, without leading or trailing spaces. */
    public static String blankToNull(String value) {
        if (value == null) return null;
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
