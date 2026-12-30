package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.RegisterSupplierPaymentCommand;
import com.sanigest.validation.ValidationErrors;

/**
 * Form rules of a supplier payment, without state or dependencies. The gRPC mapper already recorded the values it
 * could not parse (they arrive as {@code null}). What depends on the document and on the day (balance, document date,
 * today, version) is checked by {@code PayableService} with the row locked. The texts match the frontend's.
 */
public final class SupplierPaymentPolicy {

    public static final int MAX_REFERENCE = 50;
    public static final int MAX_NOTES = 500;

    static final String REQUIRED = "Es obligatorio";
    public static final String AMOUNT_POSITIVE = "Debe ser mayor que 0";
    public static final String AMOUNT_DECIMALS = "Debe tener como máximo 2 decimales";
    public static final String WITHHELD_OVER_AMOUNT = "Lo retenido debe ser menor que el pago";
    public static final String AMOUNT_OVER_BALANCE = "Supera el saldo pendiente";
    public static final String DATE_BEFORE_DOCUMENT = "No puede ser anterior a la fecha del documento";
    public static final String DATE_IN_FUTURE = "No puede ser posterior a hoy";
    public static final String REFERENCE_REQUIRED = "Es obligatoria con transferencia o cheque";

    private SupplierPaymentPolicy() {}

    public static void validate(RegisterSupplierPaymentCommand c, ValidationErrors errors) {
        if (c.amount() == null) {
            errors.reject("amount", REQUIRED);
        } else if (c.amount().scale() > 2 && c.amount().stripTrailingZeros().scale() > 2) {
            errors.reject("amount", AMOUNT_DECIMALS);
        } else if (c.amount().signum() <= 0) {
            errors.reject("amount", AMOUNT_POSITIVE);
        } else if (c.amount().compareTo(PurchasePolicy.MAX_AMOUNT) >= 0) {
            errors.reject("amount", AMOUNT_OVER_BALANCE);
        }
        if (c.paymentDate() == null) errors.reject("paymentDate", REQUIRED);
        if (c.method() == null) errors.reject("method", REQUIRED);
        if (c.accountId() == null) errors.reject("account", REQUIRED);
        if (c.reference() != null && c.reference().length() > MAX_REFERENCE) {
            errors.reject("reference", "Debe tener como máximo " + MAX_REFERENCE + " caracteres");
        } else if (c.method() != null && c.method().requiresReference() && c.reference() == null) {
            errors.reject("reference", REFERENCE_REQUIRED);
        }
        if (c.notes() != null && c.notes().length() > MAX_NOTES) {
            errors.reject("notes", "Debe tener como máximo " + MAX_NOTES + " caracteres");
        }
        WithholdingPolicy.validate(c.withholding(), errors);
        if (c.purchaseVersion() < 0) errors.reject("purchaseVersion", "No puede ser negativa");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }
}
