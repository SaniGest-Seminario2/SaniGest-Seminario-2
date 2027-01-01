package com.sanigest.catalog.inventory.exceptions;

/** Errors of the stock transfer: a single text per situation, for whoever raises or maps them. */
public final class StockTransferErrors {

    public static final String NOT_FOUND = "The transfer does not exist in the company";
    public static final String VERSION_CONFLICT = "The transfer was changed by another user";
    public static final String NOT_DRAFT = "status: transferNotDraft";
    public static final String NOT_IN_TRANSIT = "status: transferNotInTransit";
    public static final String SAME_WAREHOUSE = "transferSameWarehouse";
    public static final String INACTIVE = "warehouseInactive";
    public static final String LOT_EXPIRED = "lotExpired";
    public static final String SERIAL_NOT_TRACKED = "serialNotTracked";
    public static final String NOT_IN_TRANSFER = "transferWithoutProduct";

    private StockTransferErrors() {}
}
