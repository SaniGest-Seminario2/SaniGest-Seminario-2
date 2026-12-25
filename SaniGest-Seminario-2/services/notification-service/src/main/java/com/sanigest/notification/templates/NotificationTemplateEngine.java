package com.sanigest.notification.templates;

import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.templates.NotificationTemplateCatalog.ResolvedTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;
import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.metrics.RenderingMetrics;

/**
 * Renderiza plantillas del {@link NotificationTemplateCatalog}, en HTML y en texto plano, con dos motores Thymeleaf
 * independientes (ver {@code NotificationTemplateConfiguration}): uno solo resuelve {@code *.html} en modo HTML y el
 * otro solo {@code *.txt} en modo TEXT, así una plantilla nunca se procesa en el modo equivocado.
 * <p>
 * Responsabilidades: resolver la plantilla autorizada, comprobar que existe, validar las variables y renderizar.
 * <b>No</b> recupera secretos, no consulta PostgreSQL, no genera enlaces, no envía correos y no cambia estados.
 * <p>
 * <b>Variables</b>: solo las que declara el catálogo, con todas las obligatorias; todas {@link String} no vacíos y sin caracteres de
 * control. No se aceptan objetos (entidades, beans, mapas anidados): el contexto de la plantilla solo ve valores, y los
 * valores nunca se evalúan como expresiones. En HTML las plantillas usan {@code th:text}/{@code th:href}, que escapan
 * el contenido; {@code th:utext} está prohibido para datos externos.
 * <p>
 * Los errores no incluyen variables ni contenido renderizado, y no se registra el contenido.
 */
public class NotificationTemplateEngine {

    private static final Logger log = LoggerFactory.getLogger(NotificationTemplateEngine.class);

    static final int VARIABLE_MAX_LENGTH = 2048;
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private enum Format { HTML, TEXT }

    private final NotificationTemplateCatalog catalog;
    private final ITemplateEngine html;
    private final ITemplateEngine text;
    private final ClassLoader classLoader;
    private final RenderingMetrics metrics;

    public NotificationTemplateEngine(NotificationTemplateCatalog catalog, ITemplateEngine html, ITemplateEngine text,
                                      ClassLoader classLoader, RenderingMetrics metrics) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.html = Objects.requireNonNull(html, "html");
        this.text = Objects.requireNonNull(text, "text");
        this.classLoader = Objects.requireNonNull(classLoader, "classLoader");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /** @throws NotificationRenderingException sin contenido en el mensaje */
    public String renderHtml(TemplateIdentifier template, Map<String, ?> variables) {
        return render(Format.HTML, template, variables);
    }

    /** @throws NotificationRenderingException sin contenido en el mensaje */
    public String renderText(TemplateIdentifier template, Map<String, ?> variables) {
        return render(Format.TEXT, template, variables);
    }

    private String render(Format format, TemplateIdentifier template, Map<String, ?> variables) {
        ResolvedTemplate resolved = catalog.resolve(template);
        String resource = format == Format.HTML ? resolved.htmlResource() : resolved.textResource();
        if (classLoader.getResource(NotificationTemplateCatalog.ROOT + resource) == null) {
            metrics.templateNotFound(template.key());
            log.error("Plantilla no encontrada en el classpath: template={}, format={}", template, format);
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_NOT_FOUND);
        }
        Map<String, Object> values = validate(resolved, variables);
        String output;
        try {
            output = (format == Format.HTML ? html : text).process(resource, new Context(template.locale(), values));
        } catch (RuntimeException e) {
            // Solo el tipo: el mensaje de Thymeleaf/SpEL puede citar fragmentos de la plantilla o valores.
            log.error("Fallo al renderizar la plantilla: template={}, format={}, error={}", template, format,
                e.getClass().getSimpleName());
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_RENDERING_FAILED);
        }
        if (output == null || output.isBlank()) {
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_RENDERING_FAILED);
        }
        return output;
    }

    private static Map<String, Object> validate(ResolvedTemplate template, Map<String, ?> variables) {
        if (variables == null || !variables.keySet().containsAll(template.variables()) || !variables.keySet().stream()
                .allMatch(name -> template.variables().contains(name) || template.optional().contains(name))) {
            throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_DATA);
        }
        var values = new LinkedHashMap<String, Object>();
        for (var entry : variables.entrySet()) {
            if (!(entry.getValue() instanceof String value) || value.isBlank() || value.length() > VARIABLE_MAX_LENGTH
                || CONTROL.matcher(NotificationTemplateCatalog.MULTILINE.contains(entry.getKey())
                    ? value.replace("\n", "") : value).find()) {
                throw new NotificationRenderingException(RenderingFailure.INVALID_TEMPLATE_DATA);
            }
            values.put(entry.getKey(), value);
        }
        return values;
    }
}
