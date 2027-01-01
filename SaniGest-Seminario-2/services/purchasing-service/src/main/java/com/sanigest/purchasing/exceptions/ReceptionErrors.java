package com.sanigest.purchasing.exceptions;

/** Errors of the reception: a single text per situation, for whoever raises or maps them. */
public final class ReceptionErrors {

    public static final String DUPLICATE_SUBMISSION = "The reception is already being recorded";
    public static final String LOT_NOT_TRACKED = "lotNotTracked";
    public static final String SERIAL_NOT_TRACKED = "serialNotTracked";
    /** Same message if it does not exist, if it belongs to another company, if it is a draft, an expense or an asset, or if the id is not a UUID. */
    public static final String NOT_FOUND = "The purchase does not exist in the company or does not take receptions";
    public static final String ALREADY_COMPLETE = "The goods of the purchase were already received in full";
    public static final String VERSION_CONFLICT = "The purchase changed";

    private ReceptionErrors() {}
}
