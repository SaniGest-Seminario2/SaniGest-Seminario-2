package com.sanigest.purchasing.policy;

import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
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

    public static void validate(RegisterSupplierPaymentCommand command, ValidationErrors errors) {
        if (command.amount() == null) {
            errors.reject("amount", REQUIRED);
        } else if (command.amount().scale() > 2 && command.amount().stripTrailingZeros().scale() > 2) {
            errors.reject("amount", AMOUNT_DECIMALS);
        } else if (command.amount().signum() <= 0) {
            errors.reject("amount", AMOUNT_POSITIVE);
        } else if (command.amount().compareTo(PurchasePolicy.MAX_AMOUNT) >= 0) {
            errors.reject("amount", AMOUNT_OVER_BALANCE);
        }
        if (command.paymentDate() == null) errors.reject("paymentDate", REQUIRED);
        if (command.method() == null) errors.reject("method", REQUIRED);
        if (command.accountId() == null) errors.reject("account", REQUIRED);
        if (command.reference() != null && command.reference().length() > MAX_REFERENCE) {
            errors.reject("reference", "maxCharacters(max=" + MAX_REFERENCE + ")");
        } else if (command.method() != null && command.method().requiresReference() && command.reference() == null) {
            errors.reject("reference", REFERENCE_REQUIRED);
        }
        if (command.notes() != null && command.notes().length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
        WithholdingPolicy.validate(command.withholding(), errors);
        if (command.purchaseVersion() < 0) errors.reject("purchaseVersion", "notNegativeFeminine");
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }
}
