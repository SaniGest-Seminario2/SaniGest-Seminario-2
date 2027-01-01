package com.sanigest.purchasing.policy;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.OpeningPayable;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.utils.calculator.PurchaseCalculator;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.DominicanTaxId;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Rules of an opening balance. The texts match the frontend's. */
public final class OpeningPayablePolicy {

    public static final int MAX_NUMBER = 20;

    static final String REQUIRED = "required";
    static final String SUPPLIER_REQUIRED = "openingSupplierRequired";
    static final String DATE_IN_FUTURE = "dateInFuture";
    static final String DUE_BEFORE_DOCUMENT = "beforeInvoiceDate";
    static final String POSITIVE = "greaterThan(min=0)";
    static final String DECIMALS = "maxDecimals(max=2)";
    static final String TOO_BIG = "amountTooLarge";
    static final String ITBIS_OVER_BALANCE = "notOverBalanceDue";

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
        String name = TextNormalizer.blankToNull(row.supplierName());
        String number = TextNormalizer.blankToNull(row.number());
        BigDecimal itbis = row.itbis() == null ? PurchaseCalculator.ZERO : row.itbis();
        LocalDate dueDate = row.dueDate() == null ? row.documentDate() : row.dueDate();
        if (taxId == null && name == null) errors.reject("supplierName", SUPPLIER_REQUIRED);
        if (number == null) {
            errors.reject("number", REQUIRED);
        } else if (number.length() > MAX_NUMBER) {
            errors.reject("number", "maxCharacters(max=" + MAX_NUMBER + ")");
        }
        if (row.documentDate() == null) {
            errors.reject("documentDate", REQUIRED);
        } else {
            if (row.documentDate().isAfter(today)) errors.reject("documentDate", DATE_IN_FUTURE);
            if (dueDate.isBefore(row.documentDate())) errors.reject("dueDate", DUE_BEFORE_DOCUMENT);
        }
        if (row.balance() == null) errors.reject("balance", REQUIRED);
        else if (row.balance().signum() <= 0) errors.reject("balance", POSITIVE);
        else validateAmount("balance", row.balance(), errors);
        if (row.balance() != null && itbis.signum() > 0 && itbis.compareTo(row.balance()) > 0) {
            errors.reject("itbis", ITBIS_OVER_BALANCE);
        } else {
            validateAmount("itbis", itbis, errors);
        }
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        return new OpeningPayable(taxId, name, row.type() == null ? PurchaseType.PURCHASE : row.type(), number, row.documentDate(),
            dueDate, PurchaseCalculator.roundToCents(row.balance()), PurchaseCalculator.roundToCents(itbis));
    }

    private static void validateAmount(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, DECIMALS);
        else if (value.compareTo(PurchasePolicy.MAX_AMOUNT) >= 0) errors.reject(field, TOO_BIG);
    }
}
