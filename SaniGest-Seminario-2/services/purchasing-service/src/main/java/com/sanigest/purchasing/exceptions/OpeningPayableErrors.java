package com.sanigest.purchasing.exceptions;

/** Errors of the opening payable: a single text per situation, for whoever raises or maps them. */
public final class OpeningPayableErrors {

    public static final String TYPE_DENIED = "No access to this type of record";
    public static final String NOT_FOUND = "The opening balance does not exist in the company";
    public static final String HAS_PAYMENTS = "The opening balance already has payments and cannot be deleted";
    public static final String UNKNOWN_TAX_ID = "unknownSupplierTaxId";
    public static final String UNKNOWN_NAME = "unknownSupplierName";
    public static final String AMBIGUOUS_NAME = "ambiguousSupplierName";

    private OpeningPayableErrors() {}
}
