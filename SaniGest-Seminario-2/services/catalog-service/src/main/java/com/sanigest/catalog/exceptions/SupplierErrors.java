package com.sanigest.catalog.exceptions;

/** Errors of the supplier: a single text per situation, for whoever raises or maps them. */
public final class SupplierErrors {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "supplierNotFound";

    private SupplierErrors() {}
}
