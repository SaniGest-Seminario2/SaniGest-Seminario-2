package com.sanigest.catalog.inventory.exceptions;

/** Errors of the warehouse: a single text per situation, for whoever raises or maps them. */
public final class WarehouseErrors {

    public static final String NOT_FOUND = "warehouseNotFound";
    public static final String FOREIGN = "warehouseId: warehouseNotFound";
    public static final String INACTIVE = "warehouseId: warehouseInactive";
    public static final String DUPLICATE_CODE = "code: warehouseCodeTaken";
    public static final String DUPLICATE_NAME = "name: warehouseNameTaken";
    public static final String VERSION_CONFLICT = "The warehouse was changed by another user";

    private WarehouseErrors() {}
}
