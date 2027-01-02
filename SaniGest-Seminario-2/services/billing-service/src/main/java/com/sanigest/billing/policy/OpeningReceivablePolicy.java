package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.DominicanTaxId;
import com.sanigest.validation.utils.text.TextNormalizer;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Rules of an opening balance. The texts match the frontend's. */
public final class OpeningReceivablePolicy {

    public static final int MAX_NUMBER = 20;

    static final String REQUIRED = "required";
    static final String CUSTOMER_REQUIRED = "openingCustomerRequired";
    static final String DATE_IN_FUTURE = "dateInFuture";
    static final String DUE_BEFORE_ISSUE = "beforeInvoiceDate";
    static final String POSITIVE = "greaterThan(min=0)";
    static final String DECIMALS = "maxDecimals(max=2)";
    static final String TOO_BIG = "amountTooLarge";
    static final String ITBIS_OVER_BALANCE = "notOverBalanceDue";

    private OpeningReceivablePolicy() {}

    /**
     * Normalizes and validates. Without a due date, it is due on the invoice's day.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static OpeningReceivable apply(OpeningReceivable row, LocalDate today) {
        var errors = new ValidationErrors();
        String taxId = DominicanTaxId.normalize(row.customerTaxId());
        String name = TextNormalizer.blankToNull(row.customerName());
        String number = TextNormalizer.blankToNull(row.number());
        BigDecimal itbis = row.itbis() == null ? InvoiceCalculator.ZERO : row.itbis();
        LocalDate dueDate = row.dueDate() == null ? row.issueDate() : row.dueDate();
        if (taxId == null && name == null) errors.reject("customerName", CUSTOMER_REQUIRED);
        if (number == null) {
            errors.reject("number", REQUIRED);
        } else if (number.length() > MAX_NUMBER) {
            errors.reject("number", "maxCharacters(max=" + MAX_NUMBER + ")");
        }
        if (row.issueDate() == null) {
            errors.reject("issueDate", REQUIRED);
        } else {
            if (row.issueDate().isAfter(today)) errors.reject("issueDate", DATE_IN_FUTURE);
            if (dueDate.isBefore(row.issueDate())) errors.reject("dueDate", DUE_BEFORE_ISSUE);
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
        return new OpeningReceivable(taxId, name, number, row.issueDate(), dueDate,
            InvoiceCalculator.roundToCents(row.balance()),
            InvoiceCalculator.roundToCents(itbis));
    }

    private static void validateAmount(String field, BigDecimal value, ValidationErrors errors) {
        if (value.stripTrailingZeros().scale() > 2) errors.reject(field, DECIMALS);
        else if (value.compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject(field, TOO_BIG);
    }
}
