package com.sanigest.catalog.inventory.exceptions;

/** Errors of the stock level: a single text per situation, for whoever raises or maps them. */
public final class StockLevelErrors {

    public static final String VERSION_CONFLICT = "Another user changed this data";

    private StockLevelErrors() {}
}
