package com.sanigest.validation.utils.text;

import java.util.List;
import java.util.Set;

/** Languages of the application (the frontend's {@code LOCALES}) and the one a company starts with. */
public final class Languages {

    public static final String SPANISH = "es-DO";
    public static final String ENGLISH = "en-US";
    public static final List<String> SUPPORTED = List.of(SPANISH, ENGLISH);

    /** ISO 3166-1 alpha-2 codes of the countries where Spanish is spoken. */
    private static final Set<String> SPANISH_SPEAKING = Set.of("AR", "BO", "CL", "CO", "CR", "CU", "DO", "EC", "ES",
        "GQ", "GT", "HN", "MX", "NI", "PA", "PE", "PR", "PY", "SV", "UY", "VE");

    private Languages() {}

    /** English for any other country, also an unknown one. */
    public static String languageOf(String country) {
        return country != null && SPANISH_SPEAKING.contains(country) ? SPANISH : ENGLISH;
    }
}
