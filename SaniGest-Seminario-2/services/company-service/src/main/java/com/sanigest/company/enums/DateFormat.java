package com.sanigest.company.enums;

import java.util.Arrays;
import java.util.Optional;

/** Formato de fecha preferido para mostrar. Se persiste por nombre; viaja por su patrón ({@code DD/MM/YYYY}). */
public enum DateFormat {
    DD_MM_YYYY("DD/MM/YYYY"),
    YYYY_MM_DD("YYYY-MM-DD");

    private final String pattern;

    DateFormat(String pattern) {
        this.pattern = pattern;
    }

    public String pattern() {
        return pattern;
    }

    public static Optional<DateFormat> fromPattern(String pattern) {
        return Arrays.stream(values()).filter(f -> f.pattern.equals(pattern)).findFirst();
    }
}
