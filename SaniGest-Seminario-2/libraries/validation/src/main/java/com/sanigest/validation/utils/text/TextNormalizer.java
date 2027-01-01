package com.sanigest.validation.utils.text;

import java.text.Normalizer;
import java.util.Locale;

/** Text normalization. Optional ones arrive over gRPC, where "absent" is represented as an empty string. */
public final class TextNormalizer {

    private TextNormalizer() {}

    /** {@code null} if the value is null or only spaces; otherwise, without leading or trailing spaces. */
    public static String blankToNull(String value) {
        if (value == null) return null;
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** Form for comparing while ignoring case and accents. */
    public static String fold(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
