package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.RegisterPaymentCommand;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;

/**
 * Form rules of a collection, without state or dependencies. The gRPC mapper already recorded the values it could
 * not interpret (they arrive as {@code null}). What depends on the invoice and the day (balance, issue, today,
 * version) is checked by {@code ReceivableService} with the row locked. The texts match the frontend's.
 */
public final class PaymentPolicy {

    public static final int MAX_REFERENCE = 50;
    public static final int MAX_NOTES = 500;

    public static final String REQUIRED = "required";
    public static final String AMOUNT_POSITIVE = "greaterThan(min=0)";
    public static final String AMOUNT_DECIMALS = "maxDecimals(max=2)";
    public static final String AMOUNT_OVER_BALANCE = "overBalanceDue";
    public static final String DATE_BEFORE_ISSUE = "beforeInvoiceIssue";
    public static final String DATE_IN_FUTURE = "dateInFuture";
    public static final String REFERENCE_REQUIRED = "requiredForTransferOrCheck";

    public static final String WITHHELD_OVER_AMOUNT = "withheldOverPayment";
    static final String NO_MONEY = "allWithheld";
    public static final String ISR_OVER_NET = "isrOverNet(amount=%s)";
    public static final String ITBIS_OVER_BILLED = "itbisOverBilled(amount=%s)";

    private PaymentPolicy() {}

    private static void validateWithheld(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, AMOUNT_DECIMALS);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, WITHHELD_OVER_AMOUNT);
    }

    public static void validate(RegisterPaymentCommand command, ValidationErrors errors) {
        if (command.amount() == null) {
            errors.reject("amount", REQUIRED);
        } else if (command.amount().scale() > 2 && command.amount().stripTrailingZeros().scale() > 2) {
            errors.reject("amount", AMOUNT_DECIMALS);
        } else if (command.amount().signum() <= 0) {
            errors.reject("amount", AMOUNT_POSITIVE);
        } else if (command.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) {
            errors.reject("amount", AMOUNT_OVER_BALANCE);
        }
        if (command.paymentDate() == null) errors.reject("paymentDate", REQUIRED);
        validateWithheld("isrWithheld", command.isrWithheld(), errors);
        validateWithheld("itbisWithheld", command.itbisWithheld(), errors);
        if (command.amount() != null && command.withheld().compareTo(command.amount()) > 0) errors.reject("amount",
            WITHHELD_OVER_AMOUNT);
        if (command.onlyWithheld()) {
            if (command.method() != null) errors.reject("method", NO_MONEY);
            if (command.accountId() != null) errors.reject("account", NO_MONEY);
        } else {
            if (command.method() == null) errors.reject("method", REQUIRED);
            if (command.accountId() == null) errors.reject("account", REQUIRED);
        }
        if (command.reference() != null && command.reference().length() > MAX_REFERENCE) {
            errors.reject("reference", "maxCharacters(max=" + MAX_REFERENCE + ")");
        } else if (command.method() != null && command.method().requiresReference() && command.reference() == null) {
            errors.reject("reference", REFERENCE_REQUIRED);
        }
        if (command.notes() != null && command.notes().length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
        if (command.invoiceVersion() < 0) errors.reject("invoiceVersion", "notNegativeFeminine");
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }
}
