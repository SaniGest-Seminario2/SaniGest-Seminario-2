package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the receivable: a single text per situation, for whoever raises or maps them. */
public final class ReceivableErrors {

    public static final String DUPLICATE_SUBMISSION = "The collection is already being recorded";
    /** Same message if it does not exist, if it belongs to another company, if it is a draft or cash, or if the id is not a UUID. */
    public static final String NOT_FOUND = "The receivable does not exist in the company";
    public static final String ALREADY_PAID = "The invoice is already paid";
    public static final String VERSION_CONFLICT = "The invoice changed";

    private ReceivableErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
