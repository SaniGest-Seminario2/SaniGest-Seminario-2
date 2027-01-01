package com.sanigest.validation.utils.text;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Texts of a service in every language of {@link Languages}, from {@code texts/<name>_<language>.properties} (UTF-8). A
 * new language needs its file and nothing else. Every file must have the same keys, each with the same data
 * ({@code {company}}): otherwise it does not load.
 */
public final class LanguageTexts {

    private static final Pattern DATA = Pattern.compile("\\{(\\w+)}");

    private final Map<String, Properties> byLanguage;

    private LanguageTexts(Map<String, Properties> byLanguage) {
        this.byLanguage = byLanguage;
    }

    public static LanguageTexts load(String name) {
        var files = new LinkedHashMap<String, Properties>();
        for (String language : Languages.SUPPORTED) {
            files.computeIfAbsent(languageFile(language),
                suffix -> read("/texts/" + name + "_" + suffix + ".properties"));
        }
        var keys = files.values().iterator().next().stringPropertyNames();
        files.forEach((language, texts) -> {
            if (!texts.stringPropertyNames().equals(keys)) {
                throw new IllegalStateException("texts/" + name + "_" + language + ".properties does not have the same keys");
            }
            for (String key : keys) {
                if (!placeholdersOf(texts.getProperty(key))
                    .equals(placeholdersOf(files.values().iterator().next().getProperty(key)))) {
                    throw new IllegalStateException("texts/" + name + "_" + language + ".properties: " + key + " has other data");
                }
            }
        });
        return new LanguageTexts(files);
    }

    /** @param language one of {@link Languages#SUPPORTED} */
    public String text(String language, String key) {
        var texts = byLanguage.get(languageFile(language));
        String text = texts == null ? null : texts.getProperty(key);
        if (text == null) throw new IllegalStateException("There is no text " + key + " in " + language);
        return text;
    }

    /** The text with its data: {@code {company}} is replaced by {@code values.get("company")}, which is not read again. */
    public String text(String language, String key, Map<String, String> values) {
        return DATA.matcher(text(language, key)).replaceAll(match -> {
            String value = values.get(match.group(1));
            if (value == null) throw new IllegalStateException("The text " + key + " needs " + match.group(1));
            return Matcher.quoteReplacement(value);
        });
    }

    private static Set<String> placeholdersOf(String text) {
        return DATA.matcher(text).results().map(match -> match.group(1)).collect(Collectors.toSet());
    }

    /** The same text in every language. */
    public Collection<String> everyLanguage(String key) {
        return byLanguage.keySet().stream().map(language -> text(language, key)).toList();
    }

    /**
     * Values whose name (key {@code prefix + value}) contains the text in any language, ignoring case and accents. Empty
     * text ⇒ none.
     */
    public <E extends Enum<E>> Set<E> findMatching(Class<E> type, String prefix, String text) {
        String needle = foldText(text);
        var result = EnumSet.noneOf(type);
        if (needle.isEmpty()) return result;
        for (E value : type.getEnumConstants()) {
            if (everyLanguage(prefix + value.name()).stream()
                .anyMatch(name -> foldText(name).contains(needle))) result.add(value);
        }
        return result;
    }

    /** Form for comparing while ignoring case and accents. */
    public static String foldText(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    /** {@code es-DO} → {@code es}: two countries with the same language share the file. */
    private static String languageFile(String language) {
        return Locale.forLanguageTag(language).getLanguage();
    }

    private static Properties read(String path) {
        try (var stream = LanguageTexts.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("Missing " + path);
            var texts = new Properties();
            texts.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
            return texts;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
