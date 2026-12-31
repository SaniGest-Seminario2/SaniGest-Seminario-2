package com.sanigest.catalog.inventory.policy;

import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

/** Rules of an adjustment that do not depend on the stored stock. */
public final class StockAdjustmentPolicy {

    static final String NOTES_REQUIRED = "Explica el motivo del ajuste";
    static final String NO_CHANGE = "Es igual a las existencias actuales";
    static final String ONLY_DECREASES = "Con este motivo debe ser menor que las existencias actuales";

    private StockAdjustmentPolicy() {}

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public static void check(AdjustStockCommand command) {
        var errors = new ValidationErrors();
        var reason = command.reason();
        if (reason != StockAdjustmentReason.COUNT) {
            if (command.notes() == null) errors.reject("notes", NOTES_REQUIRED);
            for (int i = 0; i < command.lines().size(); i++) {
                var line = command.lines().get(i);
                int difference = line.counted().compareTo(line.expected());
                if (difference == 0) errors.reject(field(i), NO_CHANGE);
                else if (difference > 0 && reason.onlyDecreases()) errors.reject(field(i), ONLY_DECREASES);
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    public static String field(int line) {
        return "lines[" + line + "].countedStock";
    }
}
