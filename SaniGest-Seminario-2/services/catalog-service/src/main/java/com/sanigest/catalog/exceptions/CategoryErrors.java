package com.sanigest.catalog.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the categories: a single text per situation, for whoever raises or maps them. */
public final class CategoryErrors {

    public static final String NOT_FOUND = "categoryNotFound";
    public static final String INACTIVE = "categoryInactive";
    public static final String TYPE_MISMATCH = "categoryTypeMismatch";
    public static final String DUPLICATE_NAME = "categoryNameTaken";
    private static final String VERSION_CONFLICT = "The category was changed by another user";

    private CategoryErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }

    public static ServiceException versionConflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }
}
