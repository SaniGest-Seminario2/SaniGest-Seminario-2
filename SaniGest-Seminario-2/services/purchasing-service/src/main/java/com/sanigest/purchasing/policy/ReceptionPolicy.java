package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.command.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.command.RegisterReceptionCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.HashSet;
import java.util.UUID;

/**
 * Form of a receipt of goods, without state: {@code ReceptionService} checks what depends on the purchase (products,
 * pending, version) and on today's date. The values the mapper could not parse arrive {@code null} and already reported.
 */
public final class ReceptionPolicy {

    public static final int MAX_NOTES = 500;

    static final String REQUIRED = "required";
    static final String REPEATED = "productRepeated";
    static final String LOT_REPEATED = "repeated";
    public static final String LOT_REQUIRED = "lotRequired";
    public static final String DATE_IN_FUTURE = "dateInFuture";
    public static final String NOT_IN_PURCHASE = "productNotInPurchase";
    public static final String OVER_PENDING = "receptionOverPending(quantity=%s)";

    private record LotOf(UUID productId, String lot) {}

    private ReceptionPolicy() {}

    public static void validate(RegisterReceptionCommand command, ValidationErrors errors) {
        if (command.receptionDate() == null) errors.reject("receptionDate", REQUIRED);
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
        if (command.purchaseVersion() < 0) errors.reject("purchaseVersion", "notNegativeFeminine");
        if (command.notes() != null && command.notes().length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
        if (command.lines().isEmpty() || command.lines().size() > PurchasePolicy.MAX_LINES) {
            errors.reject("lines", "linesBetween(min=1|max=" + PurchasePolicy.MAX_LINES + ")");
            return;
        }
        var seen = new HashSet<LotOf>();
        for (int i = 0; i < command.lines().size(); i++) {
            ReceptionLineCommand line = command.lines().get(i);
            String path = "lines[" + i + "].";
            if (line.productId() == null) errors.reject(path + "productId", REQUIRED);
            else if (!seen.add(new LotOf(line.productId(), line.lot()))) {
                if (line.lot() == null) errors.reject(path + "productId", REPEATED);
                else errors.reject(path + "lot", LOT_REPEATED);
            }
            if (line.lot() == null && line.expiresOn() != null) errors.reject(path + "lot", LOT_REQUIRED);
            if (line.lot() != null && line.lot().length() > ReceptionLineCommand.MAX_LOT) {
                errors.reject(path + "lot", "maxCharacters(max=" + ReceptionLineCommand.MAX_LOT + ")");
            }
            PurchasePolicy.validatePositive(line.quantity(), PurchasePolicy.MAX_QUANTITY_DECIMALS, path + "quantity",
                errors);
        }
    }
}
