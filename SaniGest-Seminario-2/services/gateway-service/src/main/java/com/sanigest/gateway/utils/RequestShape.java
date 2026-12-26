package com.sanigest.gateway.utils;

import com.sanigest.gateway.grpc.GatewayGrpcCalls;
import com.sanigest.http.response.ApiResponse;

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
 * Validación de <b>forma</b> de rutas, parámetros y cuerpos JSON en el Gateway (la autorización y las reglas de negocio
 * son de los servicios). Acumula todos los problemas como {@code campo: mensaje} para responder un único 400. Los
 * mensajes nunca repiten el valor recibido (podría ser un correo o un token).
 */
public final class RequestShape {

    public static final int MAX_PAGE = 10_000;
    public static final int MAX_SIZE = 100;
    private static final int MAX_FIELD_NAME = 40;

    private final List<String> problems;
    /** Ruta del objeto anidado que se valida ({@code lines[0].}); vacía en el cuerpo raíz. */
    private final String prefix;

    public RequestShape() {
        this(new ArrayList<>(), "");
    }

    private RequestShape(List<String> problems, String prefix) {
        this.problems = problems;
        this.prefix = prefix;
    }

    /**
     * Vista para validar un objeto anidado: sus problemas se acumulan en esta misma instancia con la ruta delante
     * ({@code lines[0].quantity: Es obligatorio}).
     */
    public RequestShape nested(String path) {
        return new RequestShape(problems, prefix + path + ".");
    }

    /** Objeto JSON opcional; ausente o {@code null} ⇒ {@code null}. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> optionalObject(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return null;
        }
        if (!(value instanceof Map<?, ?> map)) {
            problems.add(prefix + field + ": Debe ser un objeto");
            return null;
        }
        return (Map<String, Object>) map;
    }

    /**
     * Lista opcional de objetos JSON de a lo sumo {@code max} elementos; ausente ⇒ vacía. Un elemento que no es un
     * objeto se informa con su índice ({@code lines[2]: Debe ser un objeto}) y se omite.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> objectList(Map<String, Object> json, String field, int max) {
        Object value = json.get(field);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list) || list.size() > max) {
            problems.add(prefix + field + ": Debe ser una lista de como máximo " + max + " elementos");
            return List.of();
        }
        var result = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) instanceof Map<?, ?> item) {
                result.add((Map<String, Object>) item);
            } else {
                problems.add(prefix + field + "[" + i + "]: Debe ser un objeto");
                result.add(null);
            }
        }
        return result;
    }

    /**
     * Filas de una importación ({@code rows}): entre 1 y {@code max}, cada una con solo las propiedades de
     * {@code allowed}. {@code row} convierte cada fila con una vista que ya antepone su posición.
     */
    public <T> List<T> importRows(Map<String, Object> json, int max, Set<String> allowed,
            BiFunction<Map<String, Object>, RequestShape, T> row) {
        onlyAllowed(json, Set.of("rows", "validateOnly"));
        var rows = objectList(json, "rows", max);
        if (rows.isEmpty() && problems.isEmpty()) {
            problems.add(prefix + "rows: Es obligatorio");
        }
        var result = new ArrayList<T>();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i) == null) continue;
            var shape = nested("rows[" + i + "]");
            result.add(row.apply(rows.get(i), shape));
            shape.onlyAllowed(rows.get(i), allowed);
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
            // se informa abajo
        }
        problems.add("companyId: Debe ser un identificador positivo");
        return 0;
    }

    /** UUID en forma canónica (minúsculas con guiones), como los emiten los servicios. */
    public String uuid(String field, String value) {
        if (value != null) {
            try {
                if (UUID.fromString(value).toString().equals(value.toLowerCase(Locale.ROOT)) && value.length() == 36) {
                    return value.toLowerCase(Locale.ROOT);
                }
            } catch (IllegalArgumentException ignored) {
                // se informa abajo
            }
        }
        problems.add(prefix + field + ": Debe ser un UUID válido");
        return "";
    }

    /** Entero opcional en [min, max]; ausente ⇒ {@code fallback}. */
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
            // se informa abajo
        }
        problems.add(prefix + field + ": Debe ser un entero entre " + min + " y " + max);
        return fallback;
    }

    /** Valor opcional de un enum de dominio; ausente ⇒ {@code fallback}; desconocido ⇒ problema. */
    public <E> E enumParam(String field, String value, Function<String, E> parser, E fallback, String allowed) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        E parsed = parser.apply(value.strip());
        if (parsed == null) {
            problems.add(prefix + field + ": Valor no permitido. Valores: " + allowed);
            return fallback;
        }
        return parsed;
    }

    /** Texto obligatorio de un cuerpo JSON. */
    public String requiredText(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            problems.add(prefix + field + ": Es obligatorio");
            return null;
        }
        if (!(value instanceof String text)) {
            problems.add(prefix + field + ": Debe ser texto");
            return null;
        }
        if (text.isBlank()) {
            problems.add(prefix + field + ": Es obligatorio");
            return null;
        }
        return text.strip();
    }

    /** Contraseña obligatoria: tal cual se recibió, porque los espacios de los extremos forman parte de ella. */
    public String requiredPassword(Map<String, Object> json, String field) {
        if (json.get(field) instanceof String text && !text.isEmpty()) {
            return text;
        }
        problems.add(prefix + field + ": Es obligatorio");
        return "";
    }

    /** Texto opcional de un cuerpo JSON: ausente o {@code null} ⇒ cadena vacía (así lo representa gRPC). */
    public String optionalText(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return "";
        }
        if (!(value instanceof String text)) {
            problems.add(prefix + field + ": Debe ser texto");
            return "";
        }
        return text.strip();
    }

    /** Obligatorio y con forma de UUID; {@code ""} si falta o no lo es (queda registrado). */
    public String requiredUuid(Map<String, Object> json, String field) {
        String value = requiredText(json, field);
        return value == null ? "" : uuid(field, value);
    }

    /** Como {@link #requiredUuid}, pero puede faltar. */
    public String optionalUuid(Map<String, Object> json, String field) {
        String value = optionalText(json, field);
        return value.isEmpty() ? "" : uuid(field, value);
    }

    /**
     * Entero opcional de un cuerpo JSON: ausente o {@code null} ⇒ 0 (así lo representa gRPC). Un decimal, un texto o
     * un valor fuera de {@code int} es un problema; el rango de negocio lo valida el servicio.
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
        problems.add(prefix + field + ": Debe ser un número entero");
        return 0;
    }

    /** Entero obligatorio de un cuerpo JSON; el rango lo valida el servicio. */
    public long requiredLong(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value instanceof Integer || value instanceof Long) {
            return ((Number) value).longValue();
        }
        problems.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser un número entero"));
        return 0;
    }

    /** Booleano obligatorio de un cuerpo JSON: {@code "true"} o {@code 1} no valen. */
    public boolean requiredBoolean(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value instanceof Boolean flag) {
            return flag;
        }
        problems.add(prefix + field + (value == null ? ": Es obligatorio" : ": Debe ser verdadero o falso"));
        return false;
    }

    /** Booleano opcional de un cuerpo JSON: ausente o {@code null} ⇒ {@code false}; {@code "true"} o {@code 1} no valen. */
    public boolean optionalBoolean(Map<String, Object> json, String field) {
        Object value = json.get(field);
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        problems.add(prefix + field + ": Debe ser verdadero o falso");
        return false;
    }

    /** Lista obligatoria de textos de un cuerpo JSON, con tamaño entre 1 y {@code max}. */
    public List<String> requiredTextList(Map<String, Object> json, String field, int max) {
        Object value = json.get(field);
        if (!(value instanceof List<?> list) || list.isEmpty() || list.size() > max) {
            problems.add(prefix + field + ": Debe ser una lista de entre 1 y " + max + " elementos");
            return List.of();
        }
        var result = new ArrayList<String>();
        for (Object item : list) {
            if (!(item instanceof String text) || text.isBlank()) {
                problems.add(prefix + field + ": Cada elemento debe ser texto no vacío");
                return List.of();
            }
            result.add(text.strip());
        }
        return List.copyOf(result);
    }

    /** Rechaza propiedades no permitidas (evita asignación masiva y errores de escritura silenciosos). */
    public void onlyAllowed(Map<String, Object> json, Set<String> allowed) {
        json.keySet().stream()
            .filter(name -> !allowed.contains(name))
            .sorted()
            .map(name -> prefix + (name.length() <= MAX_FIELD_NAME ? name : name.substring(0, MAX_FIELD_NAME) + "…")
                + ": campo no permitido")
            .forEach(problems::add);
    }

    public void add(String problem) {
        problems.add(problem);
    }

    public boolean hasProblems() {
        return !problems.isEmpty();
    }

    public ResponseEntity<ApiResponse<?>> badRequest() {
        return GatewayGrpcCalls.validation(String.join("; ", problems));
    }

    /**
     * Lee un cuerpo JSON (objeto) y delega; un cuerpo vacío o que no es un objeto JSON válido es 400. Se llama después
     * de comprobar el header Authorization, de modo que sin credenciales siempre es 401.
     */
    public static Mono<ResponseEntity<ApiResponse<?>>> withJsonBody(Mono<Map<String, Object>> body,
            Function<Map<String, Object>, Mono<ResponseEntity<ApiResponse<?>>>> handler) {
        return body
            .flatMap(handler)
            .switchIfEmpty(Mono.fromSupplier(RequestShape::invalidBody))
            .onErrorResume(ServerWebInputException.class, e -> Mono.just(invalidBody()));
    }

    public static ResponseEntity<ApiResponse<?>> invalidBody() {
        return GatewayGrpcCalls.validation("body: El cuerpo de la solicitud debe ser un objeto JSON válido");
    }

    public static boolean missing(String authorization) {
        return authorization == null || authorization.isBlank();
    }
}
