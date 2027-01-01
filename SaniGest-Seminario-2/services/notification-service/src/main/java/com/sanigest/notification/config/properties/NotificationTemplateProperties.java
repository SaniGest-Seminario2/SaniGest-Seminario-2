package com.sanigest.notification.config.properties;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.IllformedLocaleException;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Rendering of notification templates ({@code notification.templates.*}). It is validated on startup.
 *
 * @param defaultLocale   language/region of the emails, BCP 47 tag (e.g. {@code es-DO}). If the catalog has no
 *                        templates for its language, each template's default language is used (documented in
 *                        {@code NotificationTemplateCatalog}).
 * @param defaultTimeZone IANA time zone with which dates are shown (e.g. {@code America/Santo_Domingo}).
 *                        It only affects the presentation: dates are stored and compared as {@code Instant}.
 * @param cacheEnabled    Thymeleaf's template cache. {@code true} in production; {@code false} in development
 *                        to see changes to the templates without restarting (when run from the IDE).
 */
@ConfigurationProperties("notification.templates")
public record NotificationTemplateProperties(String defaultLocale, String defaultTimeZone, boolean cacheEnabled) {

    public NotificationTemplateProperties {
        locale(defaultLocale);
        zone(defaultTimeZone);
    }

    public Locale locale() {
        return locale(defaultLocale);
    }

    public ZoneId zone() {
        return zone(defaultTimeZone);
    }

    private static Locale locale(String tag) {
        if (tag == null || tag.isBlank()) {
            throw new IllegalArgumentException("notification.templates.default-locale is required");
        }
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag.strip()).build();
            if (locale.getLanguage().isEmpty()) {
                throw new IllegalArgumentException("notification.templates.default-locale must specify a language");
            }
            return locale;
        } catch (IllformedLocaleException exception) {
            throw new IllegalArgumentException("notification.templates.default-locale is not a valid BCP 47 tag");
        }
    }

    private static ZoneId zone(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("notification.templates.default-time-zone is required");
        }
        try {
            return ZoneId.of(id.strip());
        } catch (DateTimeException exception) {
            throw new IllegalArgumentException("notification.templates.default-time-zone is not a valid time zone");
        }
    }
}
