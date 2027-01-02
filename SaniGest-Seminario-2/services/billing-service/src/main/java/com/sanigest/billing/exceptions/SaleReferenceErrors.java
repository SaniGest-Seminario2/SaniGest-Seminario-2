package com.sanigest.billing.exceptions;

/** Errors of the sale reference: a single text per situation, for whoever raises or maps them. */
public final class SaleReferenceErrors {

    public static final String CUSTOMER_NOT_FOUND = "customerNotFound";
    public static final String CUSTOMER_INACTIVE = "customerInactive";
    public static final String PRODUCT_NOT_FOUND = "productNotFound";
    public static final String PRODUCT_TYPE = "productOrService";
    public static final String PRODUCT_INACTIVE = "productInactive";
    public static final String PRODUCT_HAS_VARIANTS = "productHasVariants";

    public static final String UNIT_NOT_SOLD = "unitNotSold";

    private SaleReferenceErrors() {}
}
