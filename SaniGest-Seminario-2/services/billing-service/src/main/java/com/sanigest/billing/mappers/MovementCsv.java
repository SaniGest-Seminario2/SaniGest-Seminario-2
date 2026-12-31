package com.sanigest.billing.mappers;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.policy.MovementTexts;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * CSV of income and expenses with the application's common format (the frontend's {@code shared/lib/csv.ts}): {@code ;}
 * separator, UTF-8 BOM for Excel, CRLF, everything quoted and formulas neutralized. The texts are those of the screen, in
 * the reader's language. The amount is unsigned: the type column gives the sign.
 */
public final class MovementCsv {

    private MovementCsv() {}

    /** @param language one of {@code Languages.SUPPORTED} */
    public static byte[] of(List<Movement> movements, String language) {
        return Stream.concat(Stream.of(List.of(MovementTexts.text(language, "csvHeaders").split("\\|"))),
                movements.stream().map(m -> row(m, language)))
            .map(fields -> fields.stream().map(MovementCsv::escape).collect(Collectors.joining(";")))
            .collect(Collectors.joining("\r\n", "\uFEFF", "")).getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> row(Movement m, String language) {
        UnaryOperator<String> say = key -> MovementTexts.text(language, key);
        String method = m.getMethod() != null ? say.apply("method_" + m.getMethod())
            : m.getType() == MovementType.INTERNAL_TRANSFER ? "" : say.apply("noMethod");
        return List.of(m.getNumber(), m.getDate().toString(), MovementTexts.concept(language, m),
            m.getCategory() == null ? "" : say.apply("category_" + m.getCategory()), say.apply("type_" + m.getType()),
            say.apply("origin_" + m.getOrigin()), method, InvoiceGrpcMapper.money(m.getAmount()),
            m.getAccountName() != null ? m.getAccountName() : say.apply("noAccount"), text(m.getDestinationAccountName()),
            say.apply(m.isVoided() ? "voided" : "csvActive"));
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /** A text that starts like a formula gets a leading {@code '}: Excel would run it. No amount is negative. */
    static String escape(String value) {
        boolean formula = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0;
        return '"' + (formula ? "'" : "") + value.replace("\"", "\"\"") + '"';
    }
}
