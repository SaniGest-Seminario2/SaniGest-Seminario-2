package com.sanigest.billing.mappers;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.policy.MovementTexts;
import com.sanigest.validation.Csv;

import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * CSV of income and expenses. The texts are those of the screen, in the reader's language. The amount is unsigned: the type
 * column gives the sign.
 */
public final class MovementCsv {

    private MovementCsv() {}

    /** @param language one of {@code Languages.SUPPORTED} */
    public static byte[] of(List<Movement> movements, String language) {
        return Csv.of(Stream.concat(Stream.of(List.of(MovementTexts.text(language, "csvHeaders").split("\\|"))),
            movements.stream().map(m -> row(m, language))).toList());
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
}
