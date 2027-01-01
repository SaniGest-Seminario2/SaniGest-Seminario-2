package com.sanigest.billing.utils.export;

import com.sanigest.billing.entity.Movement;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.mappers.InvoiceGrpcMapper;
import com.sanigest.billing.utils.text.MovementTexts;
import com.sanigest.validation.utils.export.CsvWriter;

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
        return CsvWriter.of(Stream.concat(Stream.of(List.of(MovementTexts.text(language, "csvHeaders").split("\\|"))),
            movements.stream().map(movement -> toRow(movement, language))).toList());
    }

    private static List<String> toRow(Movement movement, String language) {
        UnaryOperator<String> label = key -> MovementTexts.text(language, key);
        String method = movement.getMethod() != null ? label.apply("method_" + movement.getMethod())
            : movement.getType() == MovementType.INTERNAL_TRANSFER ? "" : label.apply("noMethod");
        return List.of(movement.getNumber(), movement.getDate().toString(),
            MovementTexts.describeConcept(language, movement),
            movement.getCategory() == null ? "" : label.apply("category_" + movement.getCategory()),
            label.apply("type_" + movement.getType()),
            label.apply("origin_" + movement.getOrigin()), method, InvoiceGrpcMapper.formatMoney(movement.getAmount()),
            movement.getAccountId() == null ? label.apply("noAccount") : MovementTexts.describeAccount(language,
                movement.getAccountName(), movement.getAccountNameCode()),
            movement.getDestinationAccountId() == null ? "" : MovementTexts.describeAccount(language,
                movement.getDestinationAccountName(), movement.getDestinationAccountNameCode()),
            label.apply(movement.isVoided() ? "voided" : "csvActive"));
    }
}
