package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the recurring invoice: a single text per situation, for whoever raises or maps them. */
public final class RecurringInvoiceErrors {

    public static final String DUPLICATE_SUBMISSION = "The recurring invoice is already being recorded";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The recurring invoice does not exist in the company";
    public static final String VERSION_CONFLICT =
        "The recurring invoice was changed by another user";
    public static final String WRONG_STATUS = "The state of the recurring invoice does not allow this operation";

    private RecurringInvoiceErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
