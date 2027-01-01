package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.RegisterMovementCommand;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.command.StartingBalanceCommand;
import com.sanigest.billing.dtos.command.VoidMovementCommand;
import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.validation.ValidationErrors;

import java.util.stream.Collectors;

/**
 * Rules of a manual movement, without state or dependencies. The gRPC mapper already recorded the values it could not
 * interpret (they arrive as {@code null}). {@code MovementService}, which knows "today", checks that the date is not
 * in the future.
 */
public final class MovementPolicy {

    public static final int MAX_CONCEPT = 200;
    public static final int MAX_PARTY = 200;
    public static final int MAX_ACCOUNT_NAME = 60;
    public static final int MAX_VOID_REASON = 500;

    static final String NOT_APPLICABLE = "notApplicableToType";
    static final String SAME_ACCOUNT = "sameAccount";
    private static final String REQUIRED = PaymentPolicy.REQUIRED;

    private MovementPolicy() {}

    public static void validate(RegisterMovementCommand command, ValidationErrors errors) {
        if (command.type() == null) errors.reject("type", REQUIRED);
        if (command.date() == null) errors.reject("date", REQUIRED);
        if (command.concept() == null) errors.reject("concept", REQUIRED);
        maxLength("concept", command.concept(), MAX_CONCEPT, errors);
        if (command.accountId() == null) errors.reject("account", REQUIRED);
        if (command.type() == MovementType.INTERNAL_TRANSFER) transfer(command, errors);
        else if (command.type() != null) incomeOrExpense(command, errors);
        if (command.category() != MovementCategory.TAX_PAYMENT) {
            if (command.taxType() != null) errors.reject("taxType", NOT_APPLICABLE);
        } else if (command.taxType() == null) {
            errors.reject("taxType", REQUIRED);
        }

        if (command.amount() == null) errors.reject("amount", REQUIRED);
        else if (command.amount().stripTrailingZeros().scale() > 2) errors.reject("amount",
            PaymentPolicy.AMOUNT_DECIMALS);
        else if (command.amount().signum() <= 0) errors.reject("amount", PaymentPolicy.AMOUNT_POSITIVE);
        else if (command.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject("amount", "overMaximum");

        maxLength("party", command.party(), MAX_PARTY, errors);
        maxLength("reference", command.reference(), PaymentPolicy.MAX_REFERENCE, errors);
        maxLength("notes", command.notes(), PaymentPolicy.MAX_NOTES, errors);
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(VoidMovementCommand command, ValidationErrors errors) {
        if (command.reason() == null) errors.reject("reason", REQUIRED);
        maxLength("reason", command.reason(), MAX_VOID_REASON, errors);
    }

    /** {@code MoneyAccountService}, which knows the account, checks that an edit without a name is of an initial one. */
    public static void validate(SaveMoneyAccountCommand command, ValidationErrors errors) {
        if (command.name() == null && command.accountId() == null) errors.reject("name", REQUIRED);
        maxLength("name", command.name(), MAX_ACCOUNT_NAME, errors);
        if (command.type() == null) errors.reject("type", REQUIRED);
    }

    /** {@code MoneyAccountService}, which knows "today", checks that the date is not in the future. */
    public static void validate(StartingBalanceCommand command, ValidationErrors errors) {
        if (command.amount() == null) errors.reject("amount", REQUIRED);
        else if (command.amount().stripTrailingZeros().scale() > 2) errors.reject("amount",
            PaymentPolicy.AMOUNT_DECIMALS);
        else if (command.amount().signum() < 0) errors.reject("amount", "notNegative");
        else if (command.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject("amount", "overMaximum");
        if (command.date() == null) errors.reject("date", REQUIRED);
    }

    private static void transfer(RegisterMovementCommand command, ValidationErrors errors) {
        if (command.category() != null) errors.reject("category", NOT_APPLICABLE);
        if (command.method() != null) errors.reject("method", NOT_APPLICABLE);
        if (command.party() != null) errors.reject("party", NOT_APPLICABLE);
        if (command.destinationAccountId() == null) errors.reject("destinationAccount", REQUIRED);
        else if (command.destinationAccountId().equals(command.accountId())) errors.reject("destinationAccount",
            SAME_ACCOUNT);
    }

    private static void incomeOrExpense(RegisterMovementCommand command, ValidationErrors errors) {
        if (command.destinationAccountId() != null) errors.reject("destinationAccount", NOT_APPLICABLE);
        if (command.category() == null) errors.reject("category", REQUIRED);
        else if (!MovementCategory.manual(command.type()).contains(command.category())) {
            errors.reject("category", "valueNotAllowedList(values=" + MovementCategory.manual(command.type()).stream()
                .map(Enum::name).collect(Collectors.joining(", ")) + ")");
        }
        if (command.method() == null) errors.reject("method", REQUIRED);
        else if (command.method().requiresReference() && command.reference() == null) {
            errors.reject("reference", PaymentPolicy.REFERENCE_REQUIRED);
        }
    }

    private static void maxLength(String field, String value, int max, ValidationErrors errors) {
        if (value != null && value.length() > max) errors.reject(field, "maxCharacters(max=" + max + ")");
    }
}
