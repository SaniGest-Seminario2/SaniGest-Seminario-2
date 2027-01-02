package com.sanigest.catalog.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the brands: a single text per situation, for whoever raises or maps them. */
public final class BrandErrors {

    public static final String NOT_FOUND = "brandNotFound";
    public static final String INACTIVE = "brandInactive";
    private static final String DUPLICATE_NAME = "name: brandNameTaken";
    private static final String VERSION_CONFLICT = "The brand was changed by another user";

    private BrandErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    public static ServiceException duplicateName() {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, DUPLICATE_NAME);
    }

    public static ServiceException versionConflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }
}
