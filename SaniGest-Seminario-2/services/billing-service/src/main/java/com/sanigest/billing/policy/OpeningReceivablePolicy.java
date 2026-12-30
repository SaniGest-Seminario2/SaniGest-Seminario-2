package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.billing.utils.Texts;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.DominicanTaxId;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Rules of an opening balance. The texts match the frontend's. */
public final class OpeningReceivablePolicy {

    public static final int MAX_NUMBER = 20;

    static final String REQUIRED = "Es obligatorio";
    static final String CUSTOMER_REQUIRED = "Indica el cliente o su cédula o RNC";
    static final String DATE_IN_FUTURE = "No puede ser posterior a hoy";
    static final String DUE_BEFORE_ISSUE = "No puede ser anterior a la fecha de la factura";
    static final String POSITIVE = "Debe ser mayor que 0";
    static final String DECIMALS = "Debe tener como máximo 2 decimales";
    static final String TOO_BIG = "El importe es demasiado grande";
    static final String ITBIS_OVER_BALANCE = "No puede superar el saldo pendiente";

    private OpeningReceivablePolicy() {}

    /**
     * Normalizes and validates. Without a due date, it is due on the invoice's day.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static OpeningReceivable apply(OpeningReceivable row, LocalDate today) {
        var errors = new ValidationErrors();
        String taxId = DominicanTaxId.normalize(row.customerTaxId());
        String name = Texts.blankToNull(row.customerName());
        String number = Texts.blankToNull(row.number());
        BigDecimal itbis = row.itbis() == null ? InvoiceCalculator.ZERO : row.itbis();
        LocalDate dueDate = row.dueDate() == null ? row.issueDate() : row.dueDate();
        if (taxId == null && name == null) errors.reject("customerName", CUSTOMER_REQUIRED);
        if (number == null) {
            errors.reject("number", REQUIRED);
        } else if (number.length() > MAX_NUMBER) {
            errors.reject("number", "Debe tener como máximo " + MAX_NUMBER + " caracteres");
        }
        if (row.issueDate() == null) {
            errors.reject("issueDate", REQUIRED);
        } else {
            if (row.issueDate().isAfter(today)) errors.reject("issueDate", DATE_IN_FUTURE);
            if (dueDate.isBefore(row.issueDate())) errors.reject("dueDate", DUE_BEFORE_ISSUE);
        }
        if (row.balance() == null) errors.reject("balance", REQUIRED);
        else if (row.balance().signum() <= 0) errors.reject("balance", POSITIVE);
        else amount("balance", row.balance(), errors);
        if (row.balance() != null && itbis.signum() > 0 && itbis.compareTo(row.balance()) > 0) {
            errors.reject("itbis", ITBIS_OVER_BALANCE);
        } else {
            amount("itbis", itbis, errors);
        }
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        return new OpeningReceivable(taxId, name, number, row.issueDate(), dueDate, InvoiceCalculator.round2(row.balance()),
            InvoiceCalculator.round2(itbis));
    }

    private static void amount(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, DECIMALS);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, TOO_BIG);
    }
}
