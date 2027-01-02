package com.sanigest.purchasing.exceptions;

import com.sanigest.purchasing.utils.export.Report606File;

/** Errors of the report606: a single text per situation, for whoever raises or maps them. */
public final class Report606Errors {

    public static final String FUTURE_MONTH = "month: futureMonth";
    public static final String WITHOUT_TAX_ID = "month: companyWithoutTaxId";
    public static final String WITHOUT_ROWS = "month: report606WithoutRows";
    public static final String TOO_MANY_ROWS = "month: reportTooManyRows(max=" + Report606File.MAX_ROWS + ")";

    private Report606Errors() {}
}
