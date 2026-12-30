package com.sanigest.http.response;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Reads the services' code and requires every message of a 400, 415 or 429 to be in {@code error-messages.properties}:
 * without a code, whoever uses the application in English would see it in Spanish. The other statuses carry no detail for
 * the user.
 */
class ErrorSourcesTest {

    private static final Path ROOT = Path.of("..", "..");
    /** They do not serve user requests, or their texts are data, queries and configuration. */
    private static final Pattern SKIPPED = Pattern.compile("notification-service"
        + "|(?:Properties|Repository\\w*|ReportRestMapper|Specifications|SupplierPaymentMovementService|CredentialsInterceptor|SimulatedElectronicInvoiceProvider)\\.java$");

    private static final Pattern COMMENT = Pattern.compile("/\\*.*?\\*/|(?<=\\s)//[^\\n]*", Pattern.DOTALL);
    private static final Pattern LITERAL =
        Pattern.compile("\"\"\".*?\"\"\"|\"((?:[^\"\\\\\\n]|\\\\.)*)\"", Pattern.DOTALL);
    private static final Pattern MARK = Pattern.compile("\u0001(\\d+)\u0002");
    private static final String CALL = "\\([^()\u0001]*(?:\\([^()]*\\)[^()\u0001]*)*\\)";
    /** A literal and what is appended to it: {@code "Debe estar entre 1 y " + MAX + " horas"}. */
    private static final Pattern CONCATENATION = Pattern.compile("\u0001\\d+\u0002(?:\\s*\\+\\s*(?:\u0001\\d+\u0002"
        + "|[\\w.]+(?:" + CALL + "(?:\\s*\\.\\w+" + CALL + ")*)?))*");
    /** The statement reports an error to the user. */
    private static final Pattern REPORTS = Pattern.compile("INVALID_ARGUMENT|RESOURCE_EXHAUSTED|UNSUPPORTED_MEDIA_TYPE"
        + "|\\b(?:reject|invalid|put|putIfAbsent|validation|requireSeat)\\(|\\b(?:shape|problems)\\.add|problems::add|\\bmessage\\s*=|String message\\(\\) default");
    private static final Pattern CONSTANT = Pattern.compile("static final String (?!\\w+_MESSAGE )(\\w+) = ");
    /** The statement uses the constant where the text does not reach the user: another status, a log or a success. */
    private static final Pattern HIDDEN = Pattern.compile("ALREADY_EXISTS|NOT_FOUND,|PERMISSION_DENIED|UNAUTHENTICATED"
        + "|UNAVAILABLE|ErrorCode\\.INTERNAL|\\b(?:conflict|denied|unary|execute)\\(|Illegal(?:Argument|State)Exception");
    private static final Pattern SPANISH = Pattern.compile("[a-záéíóúñ]{2,} [\\wáéíóúñ(]|[áéíóúñ]", Pattern.CASE_INSENSITIVE);

    /** Titles, success notices, data and texts of a 403, 404 or 409, which the search does not tell apart. */
    private static final Set<String> NOT_ERRORS = Set.of(
        "Tipo de contenido no soportado",
        "Error de validación",
        "Se requiere autenticación",
        "Acceso denegado",
        "Archivo comprobado",
        "Importación completada",
        "Recordatorio enviado",
        "Saldo inicial eliminado",
        "República Dominicana",
        "Saldo inicial",
        "La DGII no responde. Se reintenta automáticamente",
        "Content-Type: Debe ser 9",
        "Para usar el panel de plataforma, inicie sesión con la verificación en dos pasos",
        "No tienes permisos para realizar esta operación en la empresa",
        "No tienes acceso a este tipo de registro",
        "El correo de tu sesión no coincide con tu perfil. Cierra la sesión e iníciala de nuevo",
        "La invitación fue modificada por otra operación; inténtalo de nuevo",
        "La invitación no es válida o no corresponde a tu cuenta",
        "La invitación ya fue aceptada",
        "Su membresía en esta empresa no está activa",
        "Ya es miembro de esta empresa",
        "Ya existe una invitación pendiente para este correo en la empresa",
        "La operación coincidió con otro cambio; inténtalo de nuevo",
        "La configuración fue modificada por otro usuario; recárgala antes de guardar",
        "Miembro no encontrado",
        "Solo se reenvía una nota de crédito rechazada por la DGII",
        "La factura ya fue emitida y no se puede editar",
        "El movimiento ya se está registrando; recarga el listado",
        "El artículo fue modificado por otro usuario; recárgalo antes de guardar",
        "Ya existe un artículo con ese SKU en la empresa",
        "La línea del estado de cuenta no existe",
        "La empresa ya tiene una suscripción activa",
        "La suscripción no está activa: elige un plan y paga para reactivarla",
        "SaniGest suspendió esta empresa: no se puede pagar hasta que la reactive",
        "La nota ya se está registrando; recarga la operación",
        "El correo ya está asociado a otra cuenta");

    /** Errors of the Python services: {@code InvalidRange(f"{field}: Debe ser una fecha AAAA-MM-DD")}. */
    private static final Pattern PYTHON = Pattern.compile("(?:INVALID_ARGUMENT,|RESOURCE_EXHAUSTED,|InvalidRange\\(|LimitExceeded\\("
        + "|BackendExhausted\\(e\\.details\\(\\) or)\\s*f?\"([^\"]+)\"");

    private record Source(String name, List<String> literals, List<String> statements) {}

    @Test
    void everyErrorHasACode() throws IOException {
        var sources = sources();
        var missing = new TreeSet<String>();
        var unused = new TreeSet<>(ErrorCatalog.load().stringPropertyNames());
        int found = 0;
        for (Source source : sources) {
            for (String statement : source.statements()) {
                Matcher constant = CONSTANT.matcher(statement);
                boolean reports = constant.find() ? reaches(constant.group(1), source, sources)
                    : REPORTS.matcher(statement).find() && !statement.contains("IllegalArgumentException");
                if (!reports) continue;
                for (String text : texts(statement, source)) {
                    found++;
                    for (ErrorItem item : ErrorCatalog.describe(text)) {
                        if (item.code() == null) missing.add(source.name() + ": " + text);
                        else unused.remove(item.code());
                    }
                }
            }
        }
        for (String text : pythonTexts()) {
            for (ErrorItem item : ErrorCatalog.describe(text)) {
                if (item.code() == null) missing.add("Python: " + text);
                else unused.remove(item.code());
            }
        }
        // The closed month is returned as text, and the file types are joined from a list.
        unused.removeAll(Set.of("monthClosed", "contentTypes"));
        assertTrue(found > 500, "Solo se encontraron " + found + " mensajes: la búsqueda dejó de funcionar");
        assertEquals("", String.join("\n", missing), "Faltan en error-messages.properties");
        assertEquals(Set.of(), unused, "Sobran en error-messages.properties");
    }

    /** Is it used anywhere other than the places that hide the text? With no visible uses, yes is assumed. */
    private static boolean reaches(String constant, Source owner, List<Source> sources) {
        var inside = Pattern.compile("(?<![\\w.])" + constant + "\\b");
        var outside = Pattern.compile("\\b" + owner.name() + "\\." + constant + "\\b");
        boolean used = false;
        for (Source source : sources) {
            var usage = source == owner ? Pattern.compile(inside + "|" + outside) : outside;
            for (String statement : source.statements()) {
                if (statement.contains("static final String " + constant + " ") || !usage.matcher(statement).find()) continue;
                used = true;
                if (!HIDDEN.matcher(statement).find()) return true;
            }
        }
        return !used;
    }

    /** A statement's Spanish texts, with «9» in place of each piece of data. */
    private static List<String> texts(String statement, Source source) {
        var result = new ArrayList<String>();
        for (Matcher m = CONCATENATION.matcher(statement); m.find();) {
            var text = new StringBuilder();
            for (String part : m.group().split("\\s*\\+\\s*(?![^(]*\\))")) {
                Matcher mark = MARK.matcher(part);
                text.append(mark.matches() ? source.literals().get(Integer.parseInt(mark.group(1))) : "9");
            }
            String clean = text.toString().replaceAll("%,?[ds]", "9").replaceFirst("^(?:9*\\[9])?: ", "").strip();
            if (clean.endsWith(":") || text.toString().endsWith(" ")) clean += " 9";
            if (SPANISH.matcher(clean).find() && !NOT_ERRORS.contains(clean)) result.add(clean);
        }
        return result;
    }

    private static List<Source> sources() throws IOException {
        var result = new ArrayList<Source>();
        var seen = new HashSet<Path>();
        for (String group : List.of("services", "libraries")) {
            try (var files = Files.walk(ROOT.resolve(group))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                    String path = file.toString().replace('\\', '/');
                    if (path.contains("/src/main/") && !SKIPPED.matcher(path).find() && seen.add(file)) result.add(read(file));
                }
            }
        }
        return result;
    }

    private static Source read(Path file) throws IOException {
        var literals = new ArrayList<String>();
        String code = COMMENT.matcher(Files.readString(file)).replaceAll(" ");
        code = LITERAL.matcher(code).replaceAll(m -> {
            literals.add(m.group(1) == null ? "" : unescape(m.group(1)).replaceAll("\\s+", " "));
            return "\u0001" + (literals.size() - 1) + "\u0002";
        });
        String name = file.getFileName().toString().replace(".java", "");
        return new Source(name, literals, List.of(code.replaceAll("\\s+", " ").split("[;{}]")));
    }

    private static List<String> pythonTexts() throws IOException {
        var result = new ArrayList<String>();
        for (String service : List.of("analytics-service", "assistant-service")) {
            try (var files = Files.walk(ROOT.resolve("services").resolve(service).resolve("app"))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".py")).toList()) {
                    PYTHON.matcher(Files.readString(file)).results()
                        .map(m -> m.group(1).replaceFirst("^\\{\\w+}", "field").replaceAll("\\{\\w+}", "9")).forEach(result::add);
                }
            }
        }
        return result;
    }

    private static String unescape(String literal) {
        return Pattern.compile("(?<!\\\\)\\\\u([0-9a-fA-F]{4})").matcher(literal)
            .replaceAll(m -> Character.toString(Integer.parseInt(m.group(1), 16))).translateEscapes();
    }
}
