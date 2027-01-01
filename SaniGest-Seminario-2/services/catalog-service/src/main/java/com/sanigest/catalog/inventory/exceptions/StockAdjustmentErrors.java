package com.sanigest.catalog.inventory.exceptions;

/** Errors of the stock adjustment: a single text per situation, for whoever raises or maps them. */
public final class StockAdjustmentErrors {

    public static final String NOT_TRACKED = "stockNotTracked";
    public static final String PENDING_SALE = "stockPendingSale";
    public static final String LOT_REQUIRED = "lotRequired";
    public static final String LOT_NOT_TRACKED = "lotNotTracked";
    public static final String LOT_NOT_EXPIRED = "lotNotExpired";
    public static final String SERIAL_REQUIRED = "serialRequired";
    public static final String SERIAL_ONE_UNIT = "serialOneUnit";
    public static final String SERIAL_IN_STOCK = "serialInStock";

    private StockAdjustmentErrors() {}
}
