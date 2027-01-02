package com.sanigest.purchasing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the purchase: a single text per situation, for whoever raises or maps them. */
public final class PurchaseErrors {

    public static final String PRODUCT_NOT_FOUND = "productNotFound";
    public static final String NOT_A_PRODUCT = "notAProduct";
    public static final String PRODUCT_INACTIVE = "productInactive";
    public static final String PRODUCT_HAS_VARIANTS = "productHasVariants";
    public static final String UNIT_NOT_PURCHASED = "unitNotPurchased";
    public static final String RECEPTION_NEEDS_LOTS = "receptionNeedsLots";
    public static final String RECEPTION_NEEDS_SERIALS = "receptionNeedsSerials";
    public static final String DUPLICATE_SUBMISSION = "The operation is already being recorded";
    public static final String FUTURE_DATE = "documentDate: dateInFuture";
    public static final String DENIED = "No permission for this operation";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The record does not exist in the company";
    public static final String VERSION_CONFLICT = "The record was changed by another user";
    public static final String ALREADY_REGISTERED = "The record is already registered and cannot be edited";
    public static final String NCF_REPEATED = "ncf: ncfRepeated(number=%s)";
    public static final String SUPPLIER_NOT_FOUND = "supplierId: supplierNotFound";
    public static final String SUPPLIER_INACTIVE = "supplierId: supplierInactive";

    private PurchaseErrors() {}

    public static ServiceException denied() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, DENIED);
    }

    public static ServiceException alreadyRegistered() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_REGISTERED);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
