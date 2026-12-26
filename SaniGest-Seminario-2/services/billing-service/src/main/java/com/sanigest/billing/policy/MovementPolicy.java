package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.RegisterMovementCommand;
import com.sanigest.billing.dtos.SaveMoneyAccountCommand;
import com.sanigest.billing.dtos.StartingBalanceCommand;
import com.sanigest.billing.dtos.VoidMovementCommand;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.validation.ValidationErrors;

import java.util.List;
import java.util.Map;

/**
 * Reglas de un movimiento manual, sin estado ni dependencias. El mapper gRPC ya registró los valores que no pudo
 * interpretar (llegan como {@code null}). Que la fecha no sea futura lo comprueba {@code MovementService}, que conoce
 * "hoy". Los textos y las categorías coinciden con los del frontend.
 */
public final class MovementPolicy {

    public static final int MAX_CONCEPT = 200;
    public static final int MAX_PARTY = 200;
    public static final int MAX_CATEGORY = 100;
    public static final int MAX_ACCOUNT_NAME = 60;
    public static final int MAX_VOID_REASON = 500;

    /** Categorías de un movimiento manual por tipo. Una transferencia interna no lleva. */
    public static final Map<MovementType, List<String>> CATEGORIES = Map.of(
        MovementType.INCOME,
        List.of("Aportación de socios", "Préstamo recibido", "Intereses bancarios", "Otros ingresos"),
        MovementType.EXPENSE,
        List.of("Retiro de socios", "Amortización de préstamo", "Comisiones bancarias",
            "Pago de impuestos", "Otros egresos"),
        MovementType.INTERNAL_TRANSFER, List.of());

    static final String NOT_APPLICABLE = "No aplica a este tipo";
    static final String SAME_ACCOUNT = "Selecciona una cuenta diferente.";
    private static final String REQUIRED = PaymentPolicy.REQUIRED;

    private MovementPolicy() {}

    public static void validate(RegisterMovementCommand c, ValidationErrors errors) {
        if (c.type() == null) errors.reject("type", REQUIRED);
        if (c.date() == null) errors.reject("date", REQUIRED);
        if (c.concept() == null) errors.reject("concept", REQUIRED);
        maxLength("concept", c.concept(), MAX_CONCEPT, errors);
        if (c.accountId() == null) errors.reject("account", REQUIRED);
        if (c.type() == MovementType.INTERNAL_TRANSFER) transfer(c, errors);
        else if (c.type() != null) incomeOrExpense(c, errors);

        if (c.amount() == null) errors.reject("amount", REQUIRED);
        else if (c.amount().stripTrailingZeros().scale() > 2) errors.reject("amount", PaymentPolicy.AMOUNT_DECIMALS);
        else if (c.amount().signum() <= 0) errors.reject("amount", PaymentPolicy.AMOUNT_POSITIVE);
        else if (c.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject("amount", "Excede el máximo permitido");

        maxLength("party", c.party(), MAX_PARTY, errors);
        maxLength("reference", c.reference(), PaymentPolicy.MAX_REFERENCE, errors);
        maxLength("notes", c.notes(), PaymentPolicy.MAX_NOTES, errors);
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }

    public static void validate(VoidMovementCommand c, ValidationErrors errors) {
        if (c.reason() == null) errors.reject("reason", REQUIRED);
        maxLength("reason", c.reason(), MAX_VOID_REASON, errors);
    }

    public static void validate(SaveMoneyAccountCommand c, ValidationErrors errors) {
        if (c.name() == null) errors.reject("name", REQUIRED);
        maxLength("name", c.name(), MAX_ACCOUNT_NAME, errors);
        if (c.type() == null) errors.reject("type", REQUIRED);
    }

    /** Que la fecha no sea futura lo comprueba {@code MoneyAccountService}, que conoce "hoy". */
    public static void validate(StartingBalanceCommand c, ValidationErrors errors) {
        if (c.amount() == null) errors.reject("amount", REQUIRED);
        else if (c.amount().stripTrailingZeros().scale() > 2) errors.reject("amount", PaymentPolicy.AMOUNT_DECIMALS);
        else if (c.amount().signum() < 0) errors.reject("amount", "No puede ser negativo");
        else if (c.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject("amount", "Excede el máximo permitido");
        if (c.date() == null) errors.reject("date", REQUIRED);
    }

    private static void transfer(RegisterMovementCommand c, ValidationErrors errors) {
        if (c.category() != null) errors.reject("category", NOT_APPLICABLE);
        if (c.method() != null) errors.reject("method", NOT_APPLICABLE);
        if (c.party() != null) errors.reject("party", NOT_APPLICABLE);
        if (c.destinationAccountId() == null) errors.reject("destinationAccount", REQUIRED);
        else if (c.destinationAccountId().equals(c.accountId())) errors.reject("destinationAccount", SAME_ACCOUNT);
    }

    private static void incomeOrExpense(RegisterMovementCommand c, ValidationErrors errors) {
        if (c.destinationAccountId() != null) errors.reject("destinationAccount", NOT_APPLICABLE);
        if (c.category() == null) errors.reject("category", REQUIRED);
        else if (!CATEGORIES.get(c.type()).contains(c.category())) {
            errors.reject("category", "Valor no permitido. Valores: " + String.join(", ", CATEGORIES.get(c.type())));
        }
        if (c.method() == null) errors.reject("method", REQUIRED);
        else if (c.method().requiresReference() && c.reference() == null) {
            errors.reject("reference", PaymentPolicy.REFERENCE_REQUIRED);
        }
    }

    private static void maxLength(String field, String value, int max, ValidationErrors errors) {
        if (value != null && value.length() > max) errors.reject(field, "Debe tener como máximo " + max + " caracteres");
    }
}
