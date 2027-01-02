package com.sanigest.purchasing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the payable: a single text per situation, for whoever raises or maps them. */
public final class PayableErrors {

    public static final String DUPLICATE_SUBMISSION = "The payment is already being recorded";
    public static final String DENIED = "No permission for this operation";
    /** Same message if it does not exist, if it belongs to another company, if it is a draft or cash, or if the id is not a UUID. */
    public static final String NOT_FOUND = "The payable does not exist in the company";
    public static final String ALREADY_PAID = "The purchase is already paid";
    public static final String VERSION_CONFLICT = "The purchase changed";

    private PayableErrors() {}

    public static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
