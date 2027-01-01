package com.sanigest.catalog.inventory.exceptions;

/** Errors of the stock revaluation: a single text per situation, for whoever raises or maps them. */
public final class StockRevaluationErrors {

    public static final String NO_STOCK = "unitCost: revaluationNoStock";
    public static final String NO_CHANGE = "unitCost: revaluationNoChange";

    private StockRevaluationErrors() {}
}
