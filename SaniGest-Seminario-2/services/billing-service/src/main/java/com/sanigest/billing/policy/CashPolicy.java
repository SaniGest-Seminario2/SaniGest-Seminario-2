package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.CloseSessionCommand;
import com.sanigest.billing.dtos.ExtendSessionCommand;
import com.sanigest.billing.dtos.OpenSessionCommand;
import com.sanigest.billing.dtos.RegisterCollectionCommand;
import com.sanigest.billing.enums.PaymentMethod;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Cash register rules without state or dependencies: the form of each operation and the split of a collection among
 * its methods. What depends on the shift or the invoice (versions, balance) is checked by {@code CashSessionService}
 * with the rows locked. The texts match the frontend's (src/features/cash/model/cashMath.ts).
 */
public final class CashPolicy {

    public static final int MAX_TENDERS = 5;
    public static final int MAX_NOTES = PaymentPolicy.MAX_NOTES;

    /** Maximum duration of a shift, and the furthest it can expire when extending it. */
    public static final int MAX_HOURS = 12;
    public static final String HOURS_RANGE = "Debe estar entre 1 y " + MAX_HOURS + " horas";
    public static final String EXTENSION_TOO_LONG = "El turno no puede vencer a más de " + MAX_HOURS + " horas de ahora";

    static final String REQUIRED = "Es obligatorio";
    public static final String AMOUNT_NOT_NEGATIVE = "No puede ser negativo";
    public static final String TENDERS_RANGE = "Entre 1 y " + MAX_TENDERS + " medios de pago";
    public static final String EXCESS_OVER_CASH = "El excedente no puede superar el efectivo recibido";
    public static final String NOTES_REQUIRED = "Explica la diferencia del arqueo";

    private CashPolicy() {}

    public static void validate(OpenSessionCommand c, ValidationErrors errors) {
        money(c.openingFloat(), "openingFloat", errors);
        hours(c.durationHours(), "durationHours", errors);
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(ExtendSessionCommand c, ValidationErrors errors) {
        hours(c.hours(), "hours", errors);
        if (c.version() < 0) errors.reject("version", "No puede ser negativa");
    }

    private static void hours(int value, String field, ValidationErrors errors) {
        if (value < 1 || value > MAX_HOURS) errors.reject(field, HOURS_RANGE);
    }

    public static void validate(CloseSessionCommand c, ValidationErrors errors) {
        money(c.countedCash(), "countedCash", errors);
        notes(c.notes(), errors);
        if (c.version() < 0) errors.reject("version", "No puede ser negativa");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(RegisterCollectionCommand c, ValidationErrors errors) {
        if (c.tenders().isEmpty() || c.tenders().size() > MAX_TENDERS) errors.reject("tenders", TENDERS_RANGE);
        for (int i = 0; i < c.tenders().size(); i++) {
            var t = c.tenders().get(i);
            String field = "tenders[" + i + "].";
            if (t.method() == null) errors.reject(field + "method", REQUIRED);
            if (t.accountId() == null) errors.reject(field + "account", REQUIRED);
            var amount = t.amount();
            if (amount == null) {
                errors.reject(field + "amount", REQUIRED);
            } else if (amount.stripTrailingZeros().scale() > 2) {
                errors.reject(field + "amount", PaymentPolicy.AMOUNT_DECIMALS);
            } else if (amount.signum() <= 0) {
                errors.reject(field + "amount", PaymentPolicy.AMOUNT_POSITIVE);
            } else if (amount.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) {
                errors.reject(field + "amount", "Excede el máximo permitido");
            }
            if (t.reference() != null && t.reference().length() > PaymentPolicy.MAX_REFERENCE) {
                errors.reject(field + "reference", "Debe tener como máximo " + PaymentPolicy.MAX_REFERENCE + " caracteres");
            } else if (t.method() != null && t.method().requiresReference() && t.reference() == null) {
                errors.reject(field + "reference", PaymentPolicy.REFERENCE_REQUIRED);
            }
        }
        notes(c.notes(), errors);
        if (c.invoiceVersion() < 0) errors.reject("invoiceVersion", "No puede ser negativa");
        if (c.sessionVersion() < 0) errors.reject("sessionVersion", "No puede ser negativa");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    private static void money(BigDecimal value, String field, ValidationErrors errors) {
        if (value == null) errors.reject(field, REQUIRED);
        else if (value.stripTrailingZeros().scale() > 2) errors.reject(field, PaymentPolicy.AMOUNT_DECIMALS);
        else if (value.signum() < 0) errors.reject(field, AMOUNT_NOT_NEGATIVE);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, "Excede el máximo permitido");
    }

    private static void notes(String notes, ValidationErrors errors) {
        if (notes != null && notes.length() > MAX_NOTES) {
            errors.reject("notes", "Debe tener como máximo " + MAX_NOTES + " caracteres");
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
        for (var t : tenders) {
            received = received.add(t.amount());
            if (t.method() == PaymentMethod.CASH) cash = cash.add(t.amount());
        }
        BigDecimal applied = received.min(balance);
        BigDecimal change = received.subtract(applied);
        var byTender = new ArrayList<BigDecimal>();
        tenders.forEach(t -> byTender.add(t.amount()));
        BigDecimal pending = change;
        for (int i = tenders.size() - 1; i >= 0 && pending.signum() > 0; i--) {
            if (tenders.get(i).method() != PaymentMethod.CASH) continue;
            BigDecimal used = pending.min(byTender.get(i));
            byTender.set(i, byTender.get(i).subtract(used));
            pending = pending.subtract(used);
        }
        return new Split(InvoiceCalculator.round2(received), InvoiceCalculator.round2(cash),
            InvoiceCalculator.round2(applied), InvoiceCalculator.round2(change),
            InvoiceCalculator.round2(received.subtract(cash)),
            byTender.stream().map(InvoiceCalculator::round2).toList(), change.compareTo(cash) > 0);
    }
}
