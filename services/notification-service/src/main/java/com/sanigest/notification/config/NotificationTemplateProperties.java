package com.sanigest.notification.config;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.IllformedLocaleException;
import java.util.Locale;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Renderizado de plantillas de notificación ({@code notification.templates.*}). Se valida al arrancar.
 *
 * @param defaultLocale   idioma/región de los correos, etiqueta BCP 47 (p. ej. {@code es-DO}). Si el catálogo no tiene
 *                        plantillas para su idioma, se usa el idioma predeterminado de cada plantilla (documentado en
 *                        {@code NotificationTemplateCatalog}).
 * @param defaultTimeZone zona horaria IANA con la que se muestran las fechas (p. ej. {@code America/Santo_Domingo}).
 *                        Solo afecta a la presentación: las fechas se guardan y comparan como {@code Instant}.
 * @param cacheEnabled    caché de plantillas de Thymeleaf. {@code true} en producción; {@code false} en desarrollo
 *                        para ver cambios en las plantillas sin reiniciar (cuando se ejecuta desde el IDE).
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
            throw new IllegalArgumentException("notification.templates.default-locale es obligatorio");
        }
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag.strip()).build();
            if (locale.getLanguage().isEmpty()) {
                throw new IllegalArgumentException("notification.templates.default-locale debe indicar un idioma");
            }
            return locale;
        } catch (IllformedLocaleException e) {
            throw new IllegalArgumentException("notification.templates.default-locale no es una etiqueta BCP 47 válida");
        }
    }

    private static ZoneId zone(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("notification.templates.default-time-zone es obligatorio");
        }
        try {
            return ZoneId.of(id.strip());
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("notification.templates.default-time-zone no es una zona horaria válida");
        }
    }
}
