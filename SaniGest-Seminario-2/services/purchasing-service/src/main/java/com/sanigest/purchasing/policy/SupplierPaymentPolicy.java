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

    static final String REQUIRED = "required";
    public static final String AMOUNT_POSITIVE = "greaterThan(min=0)";
    public static final String AMOUNT_DECIMALS = "maxDecimals(max=2)";
    public static final String WITHHELD_OVER_AMOUNT = "withheldNotUnderPayment";
    public static final String AMOUNT_OVER_BALANCE = "overBalanceDue";
    public static final String DATE_BEFORE_DOCUMENT = "beforeDocumentDate";
    public static final String DATE_IN_FUTURE = "dateInFuture";
    public static final String REFERENCE_REQUIRED = "requiredForTransferOrCheck";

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
            errors.reject("reference", "maxCharacters(max=" + MAX_REFERENCE + ")");
        } else if (c.method() != null && c.method().requiresReference() && c.reference() == null) {
            errors.reject("reference", REFERENCE_REQUIRED);
        }
        if (c.notes() != null && c.notes().length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
        WithholdingPolicy.validate(c.withholding(), errors);
        if (c.purchaseVersion() < 0) errors.reject("purchaseVersion", "notNegativeFeminine");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }
}
