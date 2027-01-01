package com.sanigest.notification.templates;

import com.sanigest.notification.dtos.TemplateIdentifier;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.metrics.RenderingMetrics;
import com.sanigest.notification.templates.NotificationTemplateCatalog.ResolvedTemplate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/**
 * Renders templates of the {@link NotificationTemplateCatalog}, in HTML and in plain text, with two independent Thymeleaf engines
 * (see {@code NotificationTemplateConfiguration}): one only resolves {@code *.html} in HTML mode and the other only {@code *.txt} in
 * TEXT mode, so a template is never processed in the wrong mode.
 * <p>
 * Responsibilities: resolve the authorized template, check that it exists, validate the variables and render. It does <b>not</b>
 * recover secrets, query PostgreSQL, generate links, send emails or change statuses.
 * <p>
 * <b>Variables</b>: only the ones the catalog declares, with all the required ones; all of them non-empty {@link String}s without
 * control characters. Objects are not accepted (entities, beans, nested maps): the template's context only sees values, and values
 * are never evaluated as expressions. In HTML the templates use {@code th:text}/{@code th:href}, which escape the content;
 * {@code th:utext} is forbidden for external data.
 * <p>
 * The errors include neither variables nor rendered content, and the content is not logged.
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

    /** @throws NotificationRenderingException without content in the message */
    public String renderHtml(TemplateIdentifier template, Map<String, ?> variables) {
        return render(Format.HTML, template, variables);
    }

    /** @throws NotificationRenderingException without content in the message */
    public String renderText(TemplateIdentifier template, Map<String, ?> variables) {
        return render(Format.TEXT, template, variables);
    }

    private String render(Format format, TemplateIdentifier template, Map<String, ?> variables) {
        ResolvedTemplate resolved = catalog.resolve(template);
        String resource = format == Format.HTML ? resolved.htmlResource() : resolved.textResource();
        if (classLoader.getResource(NotificationTemplateCatalog.ROOT + resource) == null) {
            metrics.templateNotFound(template.key());
            log.error("Template not found on the classpath: template={}, format={}", template, format);
            throw new NotificationRenderingException(RenderingFailure.TEMPLATE_NOT_FOUND);
        }
        Map<String, Object> values = validate(resolved, variables);
        String output;
        try {
            output = (format == Format.HTML ? html : text).process(resource, new Context(template.locale(), values));
        } catch (RuntimeException exception) {
            // Only the type: Thymeleaf's/SpEL's message may quote fragments of the template or values.
            log.error("Failed to render the template: template={}, format={}, error={}", template, format,
                exception.getClass().getSimpleName());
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
