package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.CloseSessionCommand;
import com.sanigest.billing.dtos.command.ExtendSessionCommand;
import com.sanigest.billing.dtos.command.OpenSessionCommand;
import com.sanigest.billing.dtos.command.RegisterCollectionCommand;
import com.sanigest.billing.enums.type.PaymentMethod;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Cash register rules without state or dependencies: the form of each operation and the split of a collection among
 * its methods. What depends on the shift or the invoice (versions, balance) is checked by {@code CashSessionService}
 * with the rows locked. The texts match the frontend's (src/services/cash/cashMath.ts).
 */
public final class CashPolicy {

    public static final int MAX_TENDERS = 5;
    public static final int MAX_NOTES = PaymentPolicy.MAX_NOTES;

    /** Maximum duration of a shift, and the furthest it can expire when extending it. */
    public static final int MAX_HOURS = 12;
    public static final String HOURS_RANGE = "hoursBetween(min=1|max=" + MAX_HOURS + ")";
    public static final String EXTENSION_TOO_LONG = "shiftTooLong(max=" + MAX_HOURS + ")";

    static final String REQUIRED = "required";
    public static final String AMOUNT_NOT_NEGATIVE = "notNegative";
    public static final String TENDERS_RANGE = "tendersBetween(min=1|max=" + MAX_TENDERS + ")";
    public static final String EXCESS_OVER_CASH = "excessOverCash";
    public static final String NOTES_REQUIRED = "cashDifferenceNotes";

    private CashPolicy() {}

    public static void validate(OpenSessionCommand command, ValidationErrors errors) {
        validateMoney(command.openingFloat(), "openingFloat", errors);
        validateHours(command.durationHours(), "durationHours", errors);
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(ExtendSessionCommand command, ValidationErrors errors) {
        validateHours(command.hours(), "hours", errors);
        if (command.version() < 0) errors.reject("version", "notNegativeFeminine");
    }

    private static void validateHours(int value, String field, ValidationErrors errors) {
        if (value < 1 || value > MAX_HOURS) errors.reject(field, HOURS_RANGE);
    }

    public static void validate(CloseSessionCommand command, ValidationErrors errors) {
        validateMoney(command.countedCash(), "countedCash", errors);
        validateNotes(command.notes(), errors);
        if (command.version() < 0) errors.reject("version", "notNegativeFeminine");
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(RegisterCollectionCommand command, ValidationErrors errors) {
        if (command.tenders().isEmpty() || command.tenders().size() > MAX_TENDERS) errors.reject("tenders",
            TENDERS_RANGE);
        for (int i = 0; i < command.tenders().size(); i++) {
            var tender = command.tenders().get(i);
            String field = "tenders[" + i + "].";
            if (tender.method() == null) errors.reject(field + "method", REQUIRED);
            if (tender.accountId() == null) errors.reject(field + "account", REQUIRED);
            var amount = tender.amount();
            if (amount == null) {
                errors.reject(field + "amount", REQUIRED);
            } else if (amount.stripTrailingZeros().scale() > 2) {
                errors.reject(field + "amount", PaymentPolicy.AMOUNT_DECIMALS);
            } else if (amount.signum() <= 0) {
                errors.reject(field + "amount", PaymentPolicy.AMOUNT_POSITIVE);
            } else if (amount.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) {
                errors.reject(field + "amount", "overMaximum");
            }
            if (tender.reference() != null && tender.reference().length() > PaymentPolicy.MAX_REFERENCE) {
                errors.reject(field + "reference", "maxCharacters(max=" + PaymentPolicy.MAX_REFERENCE + ")");
            } else if (tender.method() != null && tender.method().requiresReference() && tender.reference() == null) {
                errors.reject(field + "reference", PaymentPolicy.REFERENCE_REQUIRED);
            }
        }
        validateNotes(command.notes(), errors);
        if (command.invoiceVersion() < 0) errors.reject("invoiceVersion", "notNegativeFeminine");
        if (command.sessionVersion() < 0) errors.reject("sessionVersion", "notNegativeFeminine");
        if (command.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    private static void validateMoney(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) errors.reject(field, REQUIRED);
        else if (value.stripTrailingZeros().scale() > 2) errors.reject(field, PaymentPolicy.AMOUNT_DECIMALS);
        else if (value.signum() < 0) errors.reject(field, AMOUNT_NOT_NEGATIVE);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, "overMaximum");
    }

    private static void validateNotes(String notes, ValidationErrors errors) {
        if (notes != null && notes.length() > MAX_NOTES) {
            errors.reject("notes", "maxCharacters(max=" + MAX_NOTES + ")");
        }
    }

    /**
     * Split of a collection: what is applied is {@code min(recibido, saldo)} and the excess is change, which can only
     * come out of the cash. {@code appliedByTender} is what each method applies to the invoice (the change is deducted
     * from the cash methods, from last to first); {@code excessOverCash} indicates that the change exceeds the cash.
     */
    public record Split(BigDecimal received, BigDecimal cash, BigDecimal applied, BigDecimal change,
            BigDecimal others, List<BigDecimal> appliedByTender, boolean excessOverCash) {}

    public static Split split(BigDecimal balance, List<RegisterCollectionCommand.Tender> tenders) {
        BigDecimal received = BigDecimal.ZERO;
        BigDecimal cash = BigDecimal.ZERO;
        for (var tender : tenders) {
            received = received.add(tender.amount());
            if (tender.method() == PaymentMethod.CASH) cash = cash.add(tender.amount());
        }
        BigDecimal applied = received.min(balance);
        BigDecimal change = received.subtract(applied);
        var byTender = new ArrayList<BigDecimal>();
        tenders.forEach(tender -> byTender.add(tender.amount()));
        BigDecimal pending = change;
        for (int i = tenders.size() - 1; i >= 0 && pending.signum() > 0; i--) {
            if (tenders.get(i).method() != PaymentMethod.CASH) continue;
            BigDecimal used = pending.min(byTender.get(i));
            byTender.set(i, byTender.get(i).subtract(used));
            pending = pending.subtract(used);
        }
        return new Split(InvoiceCalculator.roundToCents(received), InvoiceCalculator.roundToCents(cash),
            InvoiceCalculator.roundToCents(applied), InvoiceCalculator.roundToCents(change),
            InvoiceCalculator.roundToCents(received.subtract(cash)),
            byTender.stream().map(InvoiceCalculator::roundToCents).toList(), change.compareTo(cash) > 0);
    }
}
