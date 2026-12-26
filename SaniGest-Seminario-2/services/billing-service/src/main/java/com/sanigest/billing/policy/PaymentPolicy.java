package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.RegisterPaymentCommand;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;

/**
 * Reglas de forma de un cobro, sin estado ni dependencias. El mapper gRPC ya registró los valores que no pudo
 * interpretar (llegan como {@code null}). Lo que depende de la factura y del día (saldo, emisión, hoy, versión) lo
 * comprueba {@code ReceivableService} con la fila bloqueada. Los textos coinciden con los del frontend.
 */
public final class PaymentPolicy {

    public static final int MAX_REFERENCE = 50;
    public static final int MAX_NOTES = 500;

    static final String REQUIRED = "Es obligatorio";
    public static final String AMOUNT_POSITIVE = "Debe ser mayor que 0";
    public static final String AMOUNT_DECIMALS = "Debe tener como máximo 2 decimales";
    public static final String AMOUNT_OVER_BALANCE = "Supera el saldo pendiente";
    public static final String DATE_BEFORE_ISSUE = "No puede ser anterior a la emisión de la factura";
    public static final String DATE_IN_FUTURE = "No puede ser posterior a hoy";
    public static final String REFERENCE_REQUIRED = "Es obligatoria con transferencia o cheque";

    public static final String WITHHELD_OVER_AMOUNT = "Lo retenido no puede superar el monto del cobro";
    static final String NO_MONEY = "No aplica: todo el monto es retención";
    public static final String ISR_OVER_NET = "Supera el importe sin ITBIS de la factura que falta por retener: ";
    public static final String ITBIS_OVER_BILLED = "Supera el ITBIS de la factura que falta por retener: ";

    private PaymentPolicy() {}

    private static void withheld(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, AMOUNT_DECIMALS);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, WITHHELD_OVER_AMOUNT);
    }

    public static void validate(RegisterPaymentCommand c, ValidationErrors errors) {
        if (c.amount() == null) {
            errors.reject("amount", REQUIRED);
        } else if (c.amount().scale() > 2 && c.amount().stripTrailingZeros().scale() > 2) {
            errors.reject("amount", AMOUNT_DECIMALS);
        } else if (c.amount().signum() <= 0) {
            errors.reject("amount", AMOUNT_POSITIVE);
        } else if (c.amount().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) {
            errors.reject("amount", AMOUNT_OVER_BALANCE);
        }
        if (c.paymentDate() == null) errors.reject("paymentDate", REQUIRED);
        withheld("isrWithheld", c.isrWithheld(), errors);
        withheld("itbisWithheld", c.itbisWithheld(), errors);
        if (c.amount() != null && c.withheld().compareTo(c.amount()) > 0) errors.reject("amount", WITHHELD_OVER_AMOUNT);
        if (c.onlyWithheld()) {
            if (c.method() != null) errors.reject("method", NO_MONEY);
            if (c.accountId() != null) errors.reject("account", NO_MONEY);
        } else {
            if (c.method() == null) errors.reject("method", REQUIRED);
            if (c.accountId() == null) errors.reject("account", REQUIRED);
        }
        if (c.reference() != null && c.reference().length() > MAX_REFERENCE) {
            errors.reject("reference", "Debe tener como máximo " + MAX_REFERENCE + " caracteres");
        } else if (c.method() != null && c.method().requiresReference() && c.reference() == null) {
            errors.reject("reference", REFERENCE_REQUIRED);
        }
        if (c.notes() != null && c.notes().length() > MAX_NOTES) {
            errors.reject("notes", "Debe tener como máximo " + MAX_NOTES + " caracteres");
        }
        if (c.invoiceVersion() < 0) errors.reject("invoiceVersion", "No puede ser negativa");
        if (c.idempotencyKey() == null) errors.reject("idempotencyKey", REQUIRED);
    }
}
