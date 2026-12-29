package com.sanigest.http.response;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Código de cada mensaje de error que llega al usuario ({@code error-messages.properties}), para que la aplicación lo
 * muestre en su idioma. Los servicios lanzan el texto en español; aquí se reconoce y se separan sus datos.
 */
public final class ErrorCatalog {

    /** Nombre de campo: {@code taxId}, {@code lines[0].quantity}, {@code Content-Type}. Igual que en la aplicación. */
    private static final Pattern FIELD = Pattern.compile("[A-Za-z_][\\w.\\-\\[\\]]*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)(\\*?)}");

    private static final Map<String, String> EXACT = new HashMap<>();
    /** De más a menos texto fijo: así gana {@code Debe estar entre {min} y {max} horas} al mismo sin «horas». */
    private static final List<Template> TEMPLATES = new ArrayList<>();

    static {
        load().forEach((code, text) -> {
            String value = text.toString();
            if (PLACEHOLDER.matcher(value).find()) TEMPLATES.add(Template.of(code.toString(), value));
            else EXACT.put(value, code.toString());
        });
        TEMPLATES.sort(Comparator.comparingInt(Template::fixed).reversed().thenComparing(Template::code));
    }

    private ErrorCatalog() {}

    private record Template(String code, Pattern pattern, List<String> names, int fixed) {
        static Template of(String code, String text) {
            var regex = new StringBuilder();
            var names = new ArrayList<String>();
            int fixed = 0;
            int end = 0;
            for (Matcher m = PLACEHOLDER.matcher(text); m.find(); end = m.end()) {
                regex.append(Pattern.quote(text.substring(end, m.start()))).append(m.group(2).isEmpty() ? "(\\S+)" : "(.+)");
                names.add(m.group(1));
                fixed += m.start() - end;
            }
            regex.append(Pattern.quote(text.substring(end)));
            return new Template(code, Pattern.compile(regex.toString()), names, fixed + text.length() - end);
        }
    }

    /**
     * Separa {@code "campo: mensaje; campo2: mensaje"}. Un trozo sin campo delante continúa el mensaje anterior, porque
     * un mensaje puede llevar «; ». Lo que no está en el catálogo queda sin código, con su texto.
     */
    static List<ErrorItem> describe(String details) {
        var items = new ArrayList<ErrorItem>();
        String field = null;
        StringBuilder message = null;
        for (String raw : details.split(";")) {
            String part = raw.strip();
            if (part.isEmpty()) continue;
            int separator = part.indexOf(": ");
            boolean named = separator > 0 && FIELD.matcher(part.substring(0, separator)).matches();
            if (message != null && !named) {
                message.append("; ").append(part);
                continue;
            }
            if (message != null) items.add(item(field, message.toString()));
            field = named ? part.substring(0, separator) : null;
            message = new StringBuilder(named ? part.substring(separator + 2).strip() : part);
        }
        if (message != null) items.add(item(field, message.toString()));
        return List.copyOf(items);
    }

    static ErrorItem item(String field, String message) {
        String code = EXACT.get(message);
        if (code != null) return new ErrorItem(field, code, Map.of(), message);
        for (Template template : TEMPLATES) {
            Matcher matcher = template.pattern().matcher(message);
            if (!matcher.matches()) continue;
            var params = new LinkedHashMap<String, String>();
            for (int i = 0; i < template.names().size(); i++) params.put(template.names().get(i), matcher.group(i + 1));
            return new ErrorItem(field, template.code(), params, message);
        }
        return new ErrorItem(field, null, Map.of(), message);
    }

    static Properties load() {
        var properties = new Properties();
        try (var in = ErrorCatalog.class.getResourceAsStream("/error-messages.properties")) {
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties;
    }
}
