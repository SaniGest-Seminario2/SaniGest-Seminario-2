package com.sanigest.gateway.openapi;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.google.protobuf.ProtocolMessageEnum;
import com.sanigest.gateway.GatewayServiceApplication;
import com.sanigest.http.response.ErrorItem;

import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The gateway's OpenAPI document, built from the controllers and their {@link ResponseBodyType}. The frontend generates its types
 * from it.
 * <p>
 * It describes the responses. The request bodies are read property by property ({@code RequestValidator}), so here they are
 * only an object.
 */
final class OpenApiDocument {

    private static final String BASE = GatewayServiceApplication.class.getPackageName();
    private static final Map<String, Object> NULL = Map.of("type", "null");

    private final Map<String, Map<String, Object>> schemas = new TreeMap<>();
    private final Map<String, Type> named = new TreeMap<>();

    private OpenApiDocument() {}

    static Map<String, Object> build() {
        return new OpenApiDocument().document();
    }

    private Map<String, Object> document() {
        var paths = new TreeMap<String, Map<String, Object>>();
        controllers().forEach(controller -> Arrays.stream(controller.getDeclaredMethods())
            .filter(method -> AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class))
            .forEach(method -> {
                var mapping = AnnotatedElementUtils.getMergedAnnotation(method, RequestMapping.class);
                var operations = paths.computeIfAbsent(path(controller, mapping), key -> new TreeMap<>());
                var previous = operations.put(mapping.method()[0].name().toLowerCase(), operation(controller, method));
                if (previous != null) throw new IllegalStateException("Two methods for the same endpoint: " + method);
            }));
        schema(ErrorItem.class);
        // The library has no @Nullable.
        propertiesOf(schemas.get("ErrorItem")).replaceAll((name, schema) ->
            List.of("field", "code").contains(name) ? type("string", "null") : schema);
        schemas.put("Error", object(properties("success", properties("type", "boolean", "const", false), "message", type("string"),
            "data", type("string", "null"), "errors", array(ref("ErrorItem"))),
            List.of("success", "message", "data")));

        var document = new LinkedHashMap<String, Object>();
        document.put("openapi", "3.1.0");
        document.put("info", properties("title", "SaniGest", "version", "1"));
        document.put("security", List.of(Map.of("bearer", List.of())));
        document.put("paths", paths);
        document.put("components", properties("schemas", schemas,
            "securitySchemes", Map.of("bearer", properties("type", "http", "scheme", "bearer", "bearerFormat", "JWT"))));
        return document;
    }

    private static Stream<Class<?>> controllers() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        return scanner.findCandidateComponents(BASE + ".controllers").stream()
            .map(bean -> ClassUtils.resolveClassName(bean.getBeanClassName(), null));
    }

    private static String path(Class<?> controller, RequestMapping mapping) {
        var base = AnnotatedElementUtils.getMergedAnnotation(controller, RequestMapping.class);
        return (base == null ? "" : first(base.path())) + first(mapping.path());
    }

    private static String first(String[] path) {
        return path.length == 0 ? "" : path[0];
    }

    private Map<String, Object> operation(Class<?> controller, Method method) {
        var returns = method.getAnnotation(ResponseBodyType.class);
        if (returns == null) throw new IllegalStateException(method + " has no @ResponseBodyType");
        String name = controller.getSimpleName().replace("GatewayController", "");
        var operation = new LinkedHashMap<String, Object>();
        operation.put("operationId", name + "." + method.getName());
        operation.put("tags", List.of(name));
        var parameters = Arrays.stream(method.getParameters()).map(OpenApiDocument::parameter)
            .filter(parameter -> parameter != null).toList();
        if (!parameters.isEmpty()) operation.put("parameters", parameters);
        if (Arrays.stream(method.getParameters())
            .anyMatch(parameter -> parameter.isAnnotationPresent(RequestBody.class))) {
            operation.put("requestBody", content("application/json", type("object")));
        }
        operation.put("responses", properties("2XX", success(returns), "default", error()));
        return operation;
    }

    private static @Nullable Map<String, Object> parameter(Parameter parameter) {
        var path = parameter.getAnnotation(PathVariable.class);
        if (path != null) return parameter(path.value(), "path", true);
        var query = AnnotatedElementUtils.getMergedAnnotation(parameter, RequestParam.class);
        if (query != null) return parameter(query.name(), "query", query.required());
        var header = AnnotatedElementUtils.getMergedAnnotation(parameter, RequestHeader.class);
        // Authorization is not a parameter in OpenAPI: it is in "security".
        return header == null || header.name().equals(HttpHeaders.AUTHORIZATION) ? null
            : parameter(header.name(), "header", header.required());
    }

    private static Map<String, Object> parameter(String name, String location, boolean required) {
        if (name.isEmpty()) throw new IllegalStateException("A parameter in " + location + " has no name");
        return properties("name", name, "in", location, "required", required, "schema", type("string"));
    }

    private Map<String, Object> success(ResponseBodyType returns) {
        if (returns.value() == byte[].class) {
            return described("A file", content("application/octet-stream", properties("type", "string", "format", "binary")));
        }
        var data = returns.value() == Void.class ? NULL
            : returns.in() == Void.class ? schema(returns.value())
            : returns.in() == List.class ? array(schema(returns.value()))
            : page(returns.in(), returns.value());
        return described("Success", content("application/json", object(properties("success",
            properties("type", "boolean", "const", true), "message", type("string"),
            "data", returns.nullable() ? nullable(data) : data), List.of("success", "message", "data"))));
    }

    private static Map<String, Object> error() {
        return described("Error", content("application/json", ref("Error")));
    }

    private Map<String, Object> page(Class<?> page, Class<?> item) {
        return component(name(page) + "." + name(item), page, () -> record(page, item));
    }

    private Map<String, Object> schema(Class<?> type) {
        if (type == String.class) return type("string");
        if (type == boolean.class || type == Boolean.class) return type("boolean");
        if (type == int.class || type == Integer.class) return properties("type", "integer", "format", "int32");
        if (type == long.class || type == Long.class) return properties("type", "integer", "format", "int64");
        if (type == Instant.class) return properties("type", "string", "format", "date-time");
        if (type == Object.class) return Map.of();
        if (type.isRecord()) return component(name(type), type, () -> record(type, null));
        throw new IllegalStateException("OpenApiDocument does not know how to describe " + type);
    }

    /** {@code Report606Body.Row}: two inner records with the same name do not collide. */
    private static String name(Class<?> type) {
        return type.getDeclaringClass() == null ? type.getSimpleName()
            : name(type.getDeclaringClass()) + "." + type.getSimpleName();
    }

    private Map<String, Object> component(String name, Type type, Supplier<Map<String, Object>> schema) {
        var other = named.putIfAbsent(name, type);
        if (other == null) schemas.put(name, schema.get());
        else if (other != type) throw new IllegalStateException(type + " and " + other + " would have the same name");
        return ref(name);
    }

    /** Every property is always present: the optional ones without a value are {@code null}. */
    private Map<String, Object> record(Class<?> type, @Nullable Class<?> argument) {
        var properties = new LinkedHashMap<String, Object>();
        for (var component : type.getRecordComponents()) {
            if (component.getAccessor().isAnnotationPresent(JsonUnwrapped.class)) {
                properties.putAll(propertiesOf(record(component.getType(), null)));
            } else {
                properties.put(component.getName(), property(component, argument));
            }
        }
        return object(properties, List.copyOf(properties.keySet()));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> propertiesOf(Map<String, Object> schema) {
        return (Map<String, Object>) schema.get("properties");
    }

    private Map<String, Object> property(RecordComponent component, @Nullable Class<?> argument) {
        var schema = schema(component.getAnnotatedType(), component.getAnnotation(AllowedValues.class), argument);
        return isNullable(component.getAnnotatedType()) ? nullable(schema) : schema;
    }

    private Map<String, Object> schema(AnnotatedType annotated, @Nullable AllowedValues values,
        @Nullable Class<?> argument) {
        var type = annotated.getType();
        if (type instanceof TypeVariable<?>) return argument == null ? Map.of() : schema(argument);
        if (type instanceof ParameterizedType generic) {
            var arguments = ((AnnotatedParameterizedType) annotated).getAnnotatedActualTypeArguments();
            if (generic.getRawType() == List.class) return array(schema(arguments[0], values, argument));
            if (generic.getRawType() == Map.class) {
                return properties("type", "object", "additionalProperties", schema(arguments[1], values, argument));
            }
            throw new IllegalStateException("OpenApiDocument does not know how to describe " + type);
        }
        var schema = schema((Class<?>) type);
        if (values == null) return schema;
        var allowed = new LinkedHashMap<>(schema);
        allowed.remove("format");
        allowed.put("enum", allowed(values, "integer".equals(schema.get("type"))));
        return allowed;
    }

    private static List<?> allowed(AllowedValues values, boolean numbers) {
        if (values.of() == ProtocolMessageEnum.class) {
            return numbers ? Stream.of(values.value()).map(Integer::valueOf).toList() : List.of(values.value());
        }
        var names = Stream.of(values.of().getEnumConstants()).map(value -> ((Enum<?>) value).name()).toList();
        String unspecified = names.stream().filter(name -> name.endsWith("UNSPECIFIED")).findFirst().orElseThrow();
        String prefix = unspecified.substring(0, unspecified.length() - "UNSPECIFIED".length());
        return names.stream().filter(name -> !name.equals(unspecified) && !name.equals("UNRECOGNIZED"))
            .map(name -> name.startsWith(prefix) ? name.substring(prefix.length()) : name).toList();
    }

    private static boolean isNullable(AnnotatedType type) {
        return type.isAnnotationPresent(Nullable.class);
    }

    private static Map<String, Object> nullable(Map<String, Object> schema) {
        if (!schema.containsKey("type")) return Map.of("oneOf", List.of(schema, NULL));
        var nullable = new LinkedHashMap<>(schema);
        nullable.put("type", List.of(schema.get("type"), "null"));
        if (schema.get("enum") instanceof List<?> values) {
            var withNull = new ArrayList<Object>(values);
            withNull.add(null);
            nullable.put("enum", withNull);
        }
        return nullable;
    }

    private static Map<String, Object> array(Map<String, Object> items) {
        return properties("type", "array", "items", items);
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        return properties("type", "object", "properties", properties, "required", required);
    }

    private static Map<String, Object> ref(String name) {
        return Map.of("$ref", "#/components/schemas/" + name);
    }

    private static Map<String, Object> type(String... types) {
        return Map.of("type", types.length == 1 ? types[0] : List.of(types));
    }

    private static Map<String, Object> described(String description, Map<String, Object> content) {
        var response = properties("description", description);
        response.putAll(content);
        return response;
    }

    private static Map<String, Object> content(String mediaType, Map<String, Object> schema) {
        return Map.of("content", Map.of(mediaType, Map.of("schema", schema)));
    }

    private static Map<String, Object> properties(Object... pairs) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i + 1]);
        return map;
    }
}
