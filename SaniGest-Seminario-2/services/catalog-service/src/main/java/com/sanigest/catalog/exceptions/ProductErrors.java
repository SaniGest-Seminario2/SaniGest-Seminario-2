package com.sanigest.catalog.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the product: a single text per situation, for whoever raises or maps them. */
public final class ProductErrors {

    public static final String DUPLICATE_SKU = "There is already an item with that SKU in the company";
    public static final String VERSION_CONFLICT =
        "The item was changed by another user";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The item does not exist in the company";

    private ProductErrors() {}

    public static ServiceException duplicateSku() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SKU);
    }

    public static ServiceException versionConflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
