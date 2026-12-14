package com.sanigest.notification.dtos;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Identifica una plantilla: clave, versión e idioma. Es un identificador lógico, <b>no</b> una ruta: la ubicación del
 * recurso la decide {@link NotificationTemplateCatalog} a partir de valores del propio catálogo.
 * <p>
 * La clave solo admite {@code [a-z0-9]} separados por guiones: no puede contener {@code /}, {@code \}, {@code .},
 * {@code :} ni espacios, por lo que {@code ../}, {@code file:} o {@code http:} se rechazan al construirlo.
 *
 * @param key     p. ej. {@code company-invitation}
 * @param version versión positiva de la plantilla; nunca se sustituye por otra
 * @param locale  locale efectivo (su idioma selecciona la plantilla; el locale completo, el formato de fechas)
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

    /** Idioma ISO 639 que selecciona los recursos de la plantilla. */
    public String language() {
        return locale.getLanguage();
    }

    @Override
    public String toString() {
        return key + "/v" + version + "/" + locale.toLanguageTag();
    }
}
