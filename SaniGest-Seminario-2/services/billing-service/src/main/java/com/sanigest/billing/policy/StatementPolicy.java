package com.sanigest.billing.policy;

import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.utils.calculator.InvoiceCalculator;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;

/** Rules of a bank statement line being imported. */
public final class StatementPolicy {

    public static final int MAX_DESCRIPTION = 200;
    /** More identical lines than the rows that fit in a file is a caller error. */
    static final int MAX_OCCURRENCE = 2000;
    static final String NOT_ZERO = "notZero";

    private StatementPolicy() {}

    /**
     * Normalizes and validates.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}
     */
    public static StatementRow apply(StatementRow row, LocalDate today) {
        var errors = new ValidationErrors();
        String description = collapseSpaces(row.description());
        String reference = collapseSpaces(row.reference());
        int occurrence = row.occurrence() == 0 ? 1 : row.occurrence();
        if (row.date() == null) errors.reject("date", PaymentPolicy.REQUIRED);
        else if (row.date().isAfter(today)) errors.reject("date", PaymentPolicy.DATE_IN_FUTURE);
        if (description.isEmpty()) errors.reject("description", PaymentPolicy.REQUIRED);
        maxLength("description", description, MAX_DESCRIPTION, errors);
        maxLength("reference", reference, PaymentPolicy.MAX_REFERENCE, errors);
        if (row.amount() == null) errors.reject("amount", PaymentPolicy.REQUIRED);
        else if (row.amount().signum() == 0) errors.reject("amount", NOT_ZERO);
        else if (row.amount().stripTrailingZeros().scale() > 2) errors.reject("amount", PaymentPolicy.AMOUNT_DECIMALS);
        else if (row.amount().abs().compareTo(InvoicePolicy.MAX_AMOUNT) >= 0) errors.reject("amount", "overMaximum");
        if (occurrence < 1 || occurrence > MAX_OCCURRENCE) errors.reject("occurrence", "between(min=1|max=" + MAX_OCCURRENCE + ")");
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        return new StatementRow(row.date(), description, reference, InvoiceCalculator.roundToCents(row.amount()),
            occurrence);
    }

    /** The same text may arrive with different space padding depending on how the file was downloaded. */
    private static String collapseSpaces(String text) {
        return text == null ? "" : text.replaceAll("[\\s\\u00A0]+", " ").strip();
    }

    private static void maxLength(String field, String value, int max, ValidationErrors errors) {
        if (value.length() > max) errors.reject(field, "maxCharacters(max=" + max + ")");
    }
}
