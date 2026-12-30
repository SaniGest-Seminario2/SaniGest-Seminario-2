package com.sanigest.purchasing.policy;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.OpeningPayable;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.utils.Texts;
import com.sanigest.validation.DominicanTaxId;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Rules of an opening balance. The texts match the frontend's. */
public final class OpeningPayablePolicy {

    public static final int MAX_NUMBER = 20;

    static final String REQUIRED = "Es obligatorio";
    static final String SUPPLIER_REQUIRED = "Indica el proveedor o su cédula o RNC";
    static final String DATE_IN_FUTURE = "No puede ser posterior a hoy";
    static final String DUE_BEFORE_DOCUMENT = "No puede ser anterior a la fecha de la factura";
    static final String POSITIVE = "Debe ser mayor que 0";
    static final String DECIMALS = "Debe tener como máximo 2 decimales";
    static final String TOO_BIG = "El importe es demasiado grande";
    static final String ITBIS_OVER_BALANCE = "No puede superar el saldo pendiente";

    private OpeningPayablePolicy() {}

    /**
     * Normalizes and validates. Without a due date, it is due on the invoice's date; without a
     * type, it is a purchase.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static OpeningPayable apply(OpeningPayable row, LocalDate today) {
        var errors = new ValidationErrors();
        String taxId = DominicanTaxId.normalize(row.supplierTaxId());
        String name = Texts.blankToNull(row.supplierName());
        String number = Texts.blankToNull(row.number());
        BigDecimal itbis = row.itbis() == null ? PurchaseCalculator.ZERO : row.itbis();
        LocalDate dueDate = row.dueDate() == null ? row.documentDate() : row.dueDate();
        if (taxId == null && name == null) errors.reject("supplierName", SUPPLIER_REQUIRED);
        if (number == null) {
            errors.reject("number", REQUIRED);
        } else if (number.length() > MAX_NUMBER) {
            errors.reject("number", "Debe tener como máximo " + MAX_NUMBER + " caracteres");
        }
        if (row.documentDate() == null) {
            errors.reject("documentDate", REQUIRED);
        } else {
            if (row.documentDate().isAfter(today)) errors.reject("documentDate", DATE_IN_FUTURE);
            if (dueDate.isBefore(row.documentDate())) errors.reject("dueDate", DUE_BEFORE_DOCUMENT);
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
        return new OpeningPayable(taxId, name, row.type() == null ? PurchaseType.PURCHASE : row.type(), number, row.documentDate(),
            dueDate, PurchaseCalculator.round2(row.balance()), PurchaseCalculator.round2(itbis));
    }

    private static void amount(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, DECIMALS);
        else if (value.compareTo(PurchasePolicy.MAX_AMOUNT) >= 0) errors.reject(field, TOO_BIG);
    }
}
