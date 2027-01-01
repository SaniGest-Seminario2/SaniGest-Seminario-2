package com.sanigest.billing.exceptions;

/** Errors of the sales tax report: a single text per situation, for whoever raises or maps them. */
public final class SalesTaxReportErrors {

    public static final String FUTURE_MONTH = "month: futureMonth";
    public static final String WITHOUT_TAX_ID = "month: companyWithoutTaxId";
    public static final String WITHOUT_ROWS = "month: reportWithoutRows";
    public static final String TOO_MANY_ROWS = "month: reportTooManyRows(max=%d)";

    private SalesTaxReportErrors() {}
}
