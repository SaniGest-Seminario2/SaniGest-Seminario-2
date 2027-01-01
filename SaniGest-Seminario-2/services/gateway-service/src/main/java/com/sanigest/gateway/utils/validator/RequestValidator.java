package com.sanigest.gateway.utils.validator;

import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.http.response.ApiResponse;
import com.sanigest.validation.format.SerialNumbers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ServerWebInputException;

import reactor.core.publisher.Mono;

/**
 * Validation of the <b>form</b> of routes, parameters and JSON bodies in the Gateway (authorization and business rules
 * belong to the services). It accumulates all the problems as {@code campo: mensaje} to answer a single 400. The
 * messages never repeat the received value (it could be an email or a token).
 */
public final class RequestValidator {

    public static final int MAX_PAGE = 10_000;
    public static final int MAX_SIZE = 100;
    public static final int MAX_QUERY_LENGTH = 100;
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int MAX_FIELD_NAME = 40;

    private final List<String> problems;
    /** Path of the nested object being validated ({@code lines[0].}); empty in the root body. */
    private final String prefix;

    public RequestValidator() {
        this(new ArrayList<>(), "");
    }

    private RequestValidator(List<String> problems, String prefix) {
        this.problems = problems;
        this.prefix = prefix;
    }

    /**
     * View to validate a nested object: its problems accumulate in this same instance with the path in front
     * ({@code lines[0].quantity: Es obligatorio}).
     */
    public RequestValidator atPath(String path) {
        return new RequestValidator(problems, prefix + path + ".");
    }

    /** Optional JSON object; absent or {@code null} ⇒ {@code null}. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> optionalObject(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            problems.add(prefix + field + ": mustBeObject");
            return null;
        }
        return (Map<String, Object>) map;
    }

    /**
     * Optional list of JSON objects with at most {@code max} elements; absent ⇒ empty. An element that is not an
     * object is reported with its index ({@code lines[2]: Debe ser un objeto}) and skipped.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> objectList(Map<String, Object> json, String field, int max) {
        Object value = json.get(field);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list) || list.size() > max) {
            problems.add(prefix + field + ": listUpTo(max=" + max + ")");
            return List.of();
        }
        var result = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) instanceof Map<?, ?> item) {
                result.add((Map<String, Object>) item);
            } else {
                problems.add(prefix + field + "[" + i + "]: mustBeObject");
                result.add(null);
            }
        }
        return result;
    }

    /**
     * Rows of an import ({@code rows}): between 1 and {@code max}, each one with only the properties in
     * {@code allowed}. {@code row} converts each row with a view that already prepends its position.
     */
    public <T> List<T> importRows(Map<String, Object> json, int max, Set<String> allowed,
            BiFunction<Map<String, Object>, RequestValidator, T> row) {
        onlyAllowed(json, Set.of("rows", "validateOnly"));
        var rows = objectList(json, "rows", max);
        if (rows.isEmpty() && problems.isEmpty()) {
            problems.add(prefix + "rows: required");
        }
        var result = new ArrayList<T>();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i) == null) continue;
            var validator = atPath("rows[" + i + "]");
            result.add(row.apply(rows.get(i), validator));
            validator.onlyAllowed(rows.get(i), allowed);
        }
        return result;
    }

    public long companyId(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        problems.add("companyId: positiveId");
        return 0;
    }

    /** UUID in canonical form (lowercase with hyphens), as the services issue them. */
    public String requireUuid(String field, String value) {
        if (value != null) {
            try {
                if (UUID.fromString(value).toString().equals(value.toLowerCase(Locale.ROOT)) && value.length() == 36) {
                    return value.toLowerCase(Locale.ROOT);
                }
            } catch (IllegalArgumentException ignored) {
                // reported below
            }
        }
        problems.add(prefix + field + ": invalidUuid");
        return "";
    }

    /** Optional integer in [min, max]; absent ⇒ {@code fallback}. */
    public int intParam(String field, String value, int min, int max, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value.strip());
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException ignored) {
            // reported below
        }
        problems.add(prefix + field + ": integerBetween(min=" + min + "|max=" + max + ")");
        return fallback;
    }

    /** Optional value of a domain enum; absent ⇒ {@code fallback}; unknown ⇒ problem. */
    public <E> E enumParam(String field, String value, Function<String, E> parser, E fallback, String allowed) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        E parsed = parser.apply(value.strip());
        if (parsed == null) {
            problems.add(prefix + field + ": valueNotAllowedList(values=" + allowed + ")");
            return fallback;
        }
        return parsed;
    }

    /** Required value of a domain enum in a JSON body; absent or unknown ⇒ problem and {@code unspecified}. */
    public <E> E requiredEnum(Map<String, Object> json, String field, Function<String, E> parser, E unspecified,
            String allowed) {
        String text = requiredText(json, field);
        return text == null ? unspecified : enumParam(field, text, parser, unspecified, allowed);
    }

    /** Required text of a JSON body. */
    public String requiredText(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            problems.add(prefix + field + ": required");
            return null;
        }
        if (!(value instanceof String text)) {
            problems.add(prefix + field + ": mustBeText");
            return null;
        }
        if (text.isBlank()) {
            problems.add(prefix + field + ": required");
            return null;
        }
        return text.strip();
    }

    /** Required password: exactly as received, because leading and trailing spaces are part of it. */
    public String requiredPassword(Map<String, Object> json, String field) {
        if (json.get(field) instanceof String text && !text.isEmpty()) {
            return text;
        }
        problems.add(prefix + field + ": required");
        return "";
    }

    /** Optional text of a JSON body: absent or {@code null} ⇒ empty string (that is how gRPC represents it). */
    public String optionalText(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return "";
        }
        if (!(value instanceof String text)) {
            problems.add(prefix + field + ": mustBeText");
            return "";
        }
        return text.strip();
    }

    /** Required and with the form of a UUID; {@code ""} if it is missing or is not one (it is recorded). */
    public String requiredUuid(Map<String, Object> json, String field) {
        String value = requiredText(json, field);
        return value == null ? "" : requireUuid(field, value);
    }

    /** Like {@link #requiredUuid}, but it may be missing. */
    public String optionalUuid(Map<String, Object> json, String field) {
        String value = optionalText(json, field);
        return value.isEmpty() ? "" : requireUuid(field, value);
    }

    /**
     * Optional integer of a JSON body: absent or {@code null} ⇒ 0 (that is how gRPC represents it). A decimal, a
     * text or a value outside {@code int} is a problem; the service validates the business range.
     */
    public int optionalInt(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return 0;
        }
        if ((value instanceof Integer || value instanceof Long)
                && ((Number) value).longValue() == ((Number) value).intValue()) {
            return ((Number) value).intValue();
        }
        problems.add(prefix + field + ": mustBeInteger");
        return 0;
    }

    /** Required integer of a JSON body; the service validates the range. */
    public long requiredLong(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        problems.add(prefix + field + (value == null ? ": required" : ": mustBeInteger"));
        return 0;
    }

    /** Required boolean of a JSON body: {@code "true"} or {@code 1} are not valid. */
    public boolean requiredBoolean(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value instanceof Boolean flag) {
            return flag;
        }
        problems.add(prefix + field + (value == null ? ": required" : ": mustBeBoolean"));
        return false;
    }

    /** Optional boolean of a JSON body: absent or {@code null} ⇒ {@code false}; {@code "true"} or {@code 1} are not valid. */
    public boolean optionalBoolean(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        problems.add(prefix + field + ": mustBeBoolean");
        return false;
    }

    /** Optional list of texts of a JSON body; the service validates each one. Absent or {@code null} ⇒ empty. */
    public List<String> optionalTextList(Map<String, Object> json, String field, int max) {
        Object value = json.get(field);
        if (value == null) return List.of();
        if (!(value instanceof List<?> list) || list.size() > max || !list.stream().allMatch(String.class::isInstance)) {
            problems.add(prefix + field + ": listUpTo(max=" + max + ")");
            return List.of();
        }
        return list.stream().map(String.class::cast).toList();
    }

    /** Serial numbers of a line, one for each unit. */
    public List<String> parseSerials(Map<String, Object> line) {
        return optionalTextList(line, "serials", SerialNumbers.MAX_COUNT);
    }

    /** Required list of texts of a JSON body, with a size between 1 and {@code max}. */
    public List<String> requiredTextList(Map<String, Object> json, String field, int max) {
        Object value = json.get(field);
        if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > max) {
            problems.add(prefix + field + ": listBetween(min=1|max=" + max + ")");
            return List.of();
        }
        var result = new ArrayList<String>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                problems.add(prefix + field + ": itemsMustNotBeEmpty");
                return List.of();
            }
            result.add(text.strip());
        }
        return List.copyOf(result);
    }

    /** Rejects properties not allowed (it avoids mass assignment and silent typos). */
    public void onlyAllowed(Map<String, Object> json, Set<String> allowed) {
        json.keySet().stream()
            .filter(name -> !allowed.contains(name))
            .sorted()
            .map(name -> prefix + (name.length() <= MAX_FIELD_NAME ? name : name.substring(0, MAX_FIELD_NAME) + "…")
                + ": fieldNotAllowed")
            .forEach(problems::add);
    }

    public void add(String problem) {
        problems.add(problem);
    }

    public boolean hasProblems() {
        return !problems.isEmpty();
    }

    public ResponseEntity<ApiResponse<?>> badRequest() {
        return GatewayGrpcCalls.validationResponse(String.join("; ", problems));
    }

    /**
     * Reads a JSON body (object) and delegates; an empty body or one that is not a valid JSON object is 400. It is
     * called after checking the Authorization header, so without credentials it is always 401.
     */
    public static Mono<ResponseEntity<ApiResponse<?>>> withJsonBody(Mono<Map<String, Object>> body,
            Function<Map<String, Object>, Mono<ResponseEntity<ApiResponse<?>>>> handler) {
        return body
            .flatMap(handler)
            .switchIfEmpty(Mono.fromSupplier(RequestValidator::invalidBody))
            .onErrorResume(ServerWebInputException.class, exception -> Mono.just(invalidBody()));
    }

    public static ResponseEntity<ApiResponse<?>> invalidBody() {
        return GatewayGrpcCalls.validationResponse("body: invalidBody");
    }

    public static boolean isMissing(String authorization) {
        return authorization == null || authorization.isBlank();
    }
}
