package com.sanigest.catalog.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the price lists: a single text per situation, for whoever raises or maps them. */
public final class PriceListErrors {

    public static final String NOT_FOUND = "priceListNotFound";
    private static final String VERSION_CONFLICT = "The price list was changed by another user";

    private PriceListErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    public static ServiceException versionConflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }
}
