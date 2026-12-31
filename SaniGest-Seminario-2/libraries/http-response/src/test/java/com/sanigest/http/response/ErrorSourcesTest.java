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
 * Reads the services' code and requires the code of every 400, 415 or 429 to be in {@code error-messages.properties}:
 * without it, the user would only see a generic message. The other statuses carry no detail for
 * the user.
 */
class ErrorSourcesTest {

    private static final Path ROOT = Path.of("..", "..");
    /** It does not serve user requests: its texts are those of the emails, in every language. */
    private static final Pattern SKIPPED = Pattern.compile("notification-service");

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
    /** Only a code, with or without field and data: {@code taxId: required}, {@code between(min=1|max=9)}. */
    private static final Pattern CODED = Pattern.compile("(?:[^\\s:]*: )?[a-z][a-zA-Z0-9]+(?:\\(\\w+=.*\\))?");

    /**
     * Texts that are not errors: names stored as data (task LNG-02 of the plan turns them into codes), invented data of the
     * simulations and texts of the tax authority. Nothing else may be written in a language in the code.
     */
    private static final Pattern DATA = Pattern.compile("(?:MovementCsv|CashFlowPolicy|MovementPolicy|SupplierPaymentMovementService"
        + "|ProductCategory|SupplierCategory|CompanySettingsValues|CreateCustomerCommand|SubscriptionNotices|ReportRestMapper"
        + "|ElectronicInvoiceService|ProductSpecifications|ReceivableFacade|PayableFacade|Simulated\\w+Provider)$");
    private static final Pattern SPANISH_WORD = Pattern.compile("[áéíóúñÁÉÍÓÚÑ¿¡]|\\b(?:el|la|los|las|una|del|para|sin|con|debe|empresa"
        + "|factura|cuenta|obligatorio|correctamente|valor|inicia|usuario|cliente|venta|compra|tiene|deben|obtenid[oa]s?|registrad[oa]|actualizad[oa]|desconocid[oa])\\b(?! *=)");

    /** Errors of the Python services: {@code InvalidRange(f"{field}: invalidDate")}. */
    private static final Pattern PYTHON = Pattern.compile("(?:INVALID_ARGUMENT,|RESOURCE_EXHAUSTED,|InvalidRange\\(|LimitExceeded\\("
        + "|BackendExhausted\\(e\\.details\\(\\) or)\\s*f?\"([^\"]+)\"");

    /** Lone words that the search takes for a code. */
    private static final Set<String> NOT_CODES = Set.of("authorization", "earliest", "all", "true", "bootstrapServers", "otp", "status",
        "total", "message", "aeiouunaeiouun");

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
        assertTrue(found > 500, "Only found " + found + " messages: the search stopped working");
        assertEquals("", String.join("\n", missing), "Missing from error-messages.properties");
        assertEquals(Set.of(), unused, "Left over in error-messages.properties");
    }

    /** Every text a person reads belongs to the files of its language, so that adding one does not touch the code. */
    @Test
    void theCodeHasNoTextsInALanguage() throws IOException {
        var found = new TreeSet<String>();
        for (Source source : sources()) {
            if (DATA.matcher(source.name()).find()) continue;
            source.literals().stream().filter(text -> SPANISH_WORD.matcher(text).find())
                .forEach(text -> found.add(source.name() + ": " + text));
        }
        assertEquals("", String.join("\n", found));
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

    /** A statement's codes, with «9» in place of each piece of data. */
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
            // Alone, a word may also be the name of the field: the code is the last argument.
            boolean last = statement.substring(m.end()).matches("(?s)\\s*(?:\\)|$).*|\\s*\\.formatted.*");
            if (clean.contains(": ") || clean.contains("(") || last || ErrorCatalog.item(null, clean).code() != null) {
                if (CODED.matcher(clean).matches() && !NOT_CODES.contains(clean)) result.add(clean);
            }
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
        // A list joined with commas is one more piece of data.
        code = code.replaceAll("String\\.join\\(\u0001\\d+\u0002, ", "String.join(");
        return new Source(name, literals, List.of(code.replaceAll("\\s+", " ").split("[;{}]")));
    }

    private static List<String> pythonTexts() throws IOException {
        var result = new ArrayList<String>();
        for (String service : List.of("analytics-service", "assistant-service", "document-service")) {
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
