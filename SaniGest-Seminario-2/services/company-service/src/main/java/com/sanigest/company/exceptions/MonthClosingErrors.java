package com.sanigest.company.exceptions;

/** Errors of the month closing: a single text per situation, for whoever raises or maps them. */
public final class MonthClosingErrors {

    public static final String NOT_FINISHED = "month: onlyFinishedMonthClose";
    public static final String ALREADY_CLOSED = "The month is already closed";
    public static final String NOT_CLOSED = "The month is not closed";

    private MonthClosingErrors() {}
}
