package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the money account: a single text per situation, for whoever raises or maps them. */
public final class MoneyAccountErrors {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The account does not exist in the company";
    public static final String DUPLICATE_NAME = "There is already an account with that name";
    public static final String UNKNOWN = "accountNotFound";
    public static final String INACTIVE = "accountInactive";

    private MoneyAccountErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
