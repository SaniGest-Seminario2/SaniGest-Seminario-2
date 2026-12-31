package com.sanigest.company.exceptions;

/** Errors of the tax filing: a single text per situation, for whoever raises or maps them. */
public final class TaxFilingErrors {

    public static final String NOT_FINISHED = "month: onlyFinishedMonthFile";
    public static final String BAD_DATE = "filedOn: filingDateInvalid";
    public static final String ALREADY_FILED = "Already marked as filed";
    public static final String NOT_FILED = "Not marked as filed";

    private TaxFilingErrors() {}
}
