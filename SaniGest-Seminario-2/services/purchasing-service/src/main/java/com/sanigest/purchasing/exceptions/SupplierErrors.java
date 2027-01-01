package com.sanigest.purchasing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the supplier: a single text per situation, for whoever raises or maps them. */
public final class SupplierErrors {

    public static final String DUPLICATE_TAX_ID = "There is already a supplier with that document in the company";
    public static final String VERSION_CONFLICT =
        "The supplier was changed by another user";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "supplierNotFound";

    private SupplierErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
