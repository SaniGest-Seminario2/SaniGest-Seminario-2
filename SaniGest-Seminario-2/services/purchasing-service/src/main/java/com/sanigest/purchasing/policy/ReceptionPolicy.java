package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;
import com.sanigest.validation.ValidationErrors;

import java.util.HashSet;
import java.util.UUID;

/**
 * Forma de una recepción, sin estado: lo que depende de la compra (productos, pendiente, versión) y de la fecha de hoy lo
 * comprueba {@code ReceptionService}. Los valores que el mapper no pudo interpretar llegan {@code null} y ya informados.
 */
public final class ReceptionPolicy {

    public static final int MAX_NOTES = 500;

    static final String REQUIRED = "Es obligatorio";
    static final String REPEATED = "El producto está repetido";
    public static final String DATE_IN_FUTURE = "No puede ser posterior a hoy";
    public static final String NOT_IN_PURCHASE = "El producto no está en la compra";
    public static final String OVER_PENDING = "Supera lo pendiente: ";

    private ReceptionPolicy() {}

    public static void validate(RegisterReceptionCommand c, ValidationErrors errors) {
        if (c.receptionDate() == null) errors.reject("receptionDate", REQUIRED);
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
        if (c.purchaseVersion() < 0) errors.reject("purchaseVersion", "No puede ser negativa");
        if (c.notes() != null && c.notes().length() > MAX_NOTES) {
            errors.reject("notes", "Debe tener como máximo " + MAX_NOTES + " caracteres");
        }
        if (c.lines().isEmpty() || c.lines().size() > PurchasePolicy.MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + PurchasePolicy.MAX_LINES + " líneas");
            return;
        }
        var seen = new HashSet<UUID>();
        for (int i = 0; i < c.lines().size(); i++) {
            ReceptionLineCommand line = c.lines().get(i);
            String path = "lines[" + i + "].";
            if (line.productId() == null) errors.reject(path + "productId", REQUIRED);
            else if (!seen.add(line.productId())) errors.reject(path + "productId", REPEATED);
            PurchasePolicy.positive(line.quantity(), PurchasePolicy.MAX_QUANTITY_DECIMALS, path + "quantity", errors);
        }
    }
}
