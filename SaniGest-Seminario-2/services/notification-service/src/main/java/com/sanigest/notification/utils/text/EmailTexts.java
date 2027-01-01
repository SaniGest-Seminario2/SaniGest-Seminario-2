package com.sanigest.notification.utils.text;

import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.validation.utils.text.LanguageTexts;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/** Texts of the emails that are not in the templates ({@code texts/emails_<language>.properties}), in the template's language. */
public record EmailTexts(Locale locale) {

    private static final LanguageTexts TEXTS = LanguageTexts.load("emails");

    public static EmailTexts of(TemplateIdentifier template) {
        return new EmailTexts(template.locale());
    }

    public String text(String key) {
        return text(key, Map.of());
    }

    public String text(String key, Map<String, String> values) {
        return TEXTS.text(locale.toLanguageTag(), key, values);
    }

    /** Date format of the language. @param key {@code date}, {@code dateTime}... */
    public DateTimeFormatter format(String key) {
        return DateTimeFormatter.ofPattern(text(key), locale);
    }
}
