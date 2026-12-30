package com.sanigest.notification.dtos;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Identifies a template: key, version and language. It is a logical identifier, <b>not</b> a path: the resource's
 * location is decided by {@link NotificationTemplateCatalog} from the catalog's own values.
 * <p>
 * The key only accepts {@code [a-z0-9]} separated by hyphens: it cannot contain {@code /}, {@code \}, {@code .},
 * {@code :} or spaces, so {@code ../}, {@code file:} or {@code http:} are rejected when building it.
 *
 * @param key     e.g. {@code company-invitation}
 * @param version positive version of the template; it is never replaced by another
 * @param locale  effective locale (its language selects the template; the full locale, the date format)
 */
public record TemplateIdentifier(String key, int version, Locale locale) {

    public static final int KEY_MAX = 100;
    public static final int VERSION_MAX = 1000;
    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    public TemplateIdentifier {
        if (key == null || key.isEmpty() || key.length() > KEY_MAX || !KEY.matcher(key).matches()) {
            throw new IllegalArgumentException("key de plantilla inválida");
        }
        if (version <= 0 || version > VERSION_MAX) {
            throw new IllegalArgumentException("version de plantilla inválida");
        }
        Objects.requireNonNull(locale, "locale");
        if (locale.getLanguage().isEmpty()) {
            throw new IllegalArgumentException("locale de plantilla sin idioma");
        }
    }

    /** ISO 639 language that selects the template's resources. */
    public String language() {
        return locale.getLanguage();
    }

    @Override
    public String toString() {
        return key + "/v" + version + "/" + locale.toLanguageTag();
    }
}
