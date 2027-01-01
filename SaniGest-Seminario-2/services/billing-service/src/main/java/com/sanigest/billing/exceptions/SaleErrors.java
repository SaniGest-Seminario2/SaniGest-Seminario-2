package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the sale: a single text per situation, for whoever raises or maps them. */
public final class SaleErrors {

    /** Same message if it does not exist, if it belongs to another company, if it is a draft or if the id is not a UUID. */
    public static final String NOT_FOUND = "The sale does not exist in the company";

    private SaleErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
