package com.sanigest.billing.exceptions;

/** Errors of the opening receivable: a single text per situation, for whoever raises or maps them. */
public final class OpeningReceivableErrors {

    public static final String UNKNOWN_TAX_ID = "unknownCustomerTaxId";
    public static final String UNKNOWN_NAME = "unknownCustomerName";
    public static final String AMBIGUOUS_NAME = "ambiguousCustomerName";
    public static final String NOT_FOUND = "The opening balance does not exist in the company";
    public static final String HAS_PAYMENTS = "The opening balance already has collections and cannot be deleted";

    private OpeningReceivableErrors() {}
}
