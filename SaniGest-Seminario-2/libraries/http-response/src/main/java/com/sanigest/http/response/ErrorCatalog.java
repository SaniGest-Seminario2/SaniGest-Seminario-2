package com.sanigest.http.response;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Codes of the errors that reach the user ({@code error-messages.properties}). The services throw only the code and its
 * data, {@code maxCharacters(max=150)}, never a text: each language is a file in the application. Here the text in English
 * is added, for whoever uses the API without it.
 */
public final class ErrorCatalog {

    /** Field name: {@code taxId}, {@code lines[0].quantity}, {@code Content-Type}. Same as in the application. */
    private static final Pattern FIELD = Pattern.compile("[A-Za-z_][\\w.\\-\\[\\]]*");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)}");
    /** {@code between(min=1|max=100)}, or only the code. */
    private static final Pattern CODE = Pattern.compile("(\\w+)(?:\\((\\w+=.*)\\))?", Pattern.DOTALL);

    private static final Properties TEXTS = load();

    private ErrorCatalog() {}

    /**
     * Splits {@code "name: required; notes: maxCharacters(max=500)"}. A piece without a field in front continues the previous
     * one, because a piece of data may contain «; ». What is not in the catalog is left without a code, as it comes.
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
            if (message != null) items.add(toItem(field, message.toString()));
            field = named ? part.substring(0, separator) : null;
            message = new StringBuilder(named ? part.substring(separator + 2).strip() : part);
        }
        if (message != null) items.add(toItem(field, message.toString()));
        return List.copyOf(items);
    }

    /** Without a code if it is not in the catalog, or if its data is not exactly what the text needs. */
    static ErrorItem toItem(String field, String message) {
        var matcher = CODE.matcher(message);
        String text = matcher.matches() ? TEXTS.getProperty(matcher.group(1)) : null;
        if (text == null) return new ErrorItem(field, null, Map.of(), message);
        var params = new LinkedHashMap<String, String>();
        if (matcher.group(2) != null) {
            for (String param : matcher.group(2).split("\\|(?=\\w+=)")) {
                int equals = param.indexOf('=');
                params.put(param.substring(0, equals), param.substring(equals + 1));
            }
        }
        var expected = PLACEHOLDER.matcher(text).results().map(matchResult -> matchResult.group(1))
            .collect(Collectors.toSet());
        if (!params.keySet().equals(expected)) return new ErrorItem(field, null, Map.of(), message);
        for (var param : params.entrySet()) text = text.replace("{" + param.getKey() + "}", param.getValue());
        return new ErrorItem(field, matcher.group(1), params, text);
    }

    /** The same errors, to be read: {@code "name: Must be at most 150 characters"}. */
    static String joinMessages(List<ErrorItem> items) {
        return items.stream().map(errorItem -> errorItem.field() == null ? errorItem.message() : errorItem.field()
            + ": " + errorItem.message())
            .collect(Collectors.joining("; "));
    }

    static Properties load() {
        var properties = new Properties();
        try (var input = ErrorCatalog.class.getResourceAsStream("/error-messages.properties")) {
            properties.load(new InputStreamReader(input, StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return properties;
    }
}
