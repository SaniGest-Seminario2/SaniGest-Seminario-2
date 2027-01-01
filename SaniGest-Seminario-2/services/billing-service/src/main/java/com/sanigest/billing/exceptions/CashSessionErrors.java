package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the cash session: a single text per situation, for whoever raises or maps them. */
public final class CashSessionErrors {

    public static final String DUPLICATE_SUBMISSION = "The operation is already being recorded";
    /** Same message if it does not exist, or if it belongs to another company or to another cashier (without permission to see it). */
    public static final String NOT_FOUND = "The cash shift does not exist in the company";
    public static final String NO_OPEN_SESSION = "There is no open cash shift";
    public static final String ALREADY_OPEN = "There is already an open cash shift";
    public static final String SESSION_CLOSED = "The cash shift is closed";
    public static final String SESSION_EXPIRED = "The cash shift expired and must be counted and closed";
    public static final String NOT_EXTENDABLE = "This shift does not expire";
    public static final String STILL_IN_USE = "The shift is still valid: only its cashier can close it";
    public static final String SESSION_CHANGED = "The shift changed";

    private CashSessionErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
