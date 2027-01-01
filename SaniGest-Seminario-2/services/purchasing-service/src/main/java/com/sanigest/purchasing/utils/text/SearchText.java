package com.sanigest.purchasing.utils.text;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Search key without accents or uppercase ("Café" → "cafe"). It is applied equally to the stored text and to the
 * searched one, so that the search does not depend on PostgreSQL extensions like {@code unaccent}.
 */
public final class SearchText {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private SearchText() {}

    public static String toSearchKey(String value) {
        if (value == null) return "";
        return MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll("")
            .toLowerCase(Locale.ROOT).strip();
    }

    /** Joins the non-empty parts, each one normalized, separated by a line break (it does not appear in searches). */
    public static String join(Stream<String> parts) {
        return parts.filter(Objects::nonNull).map(SearchText::toSearchKey).filter(text -> !text.isEmpty())
            .collect(Collectors.joining("\n"));
    }
}
