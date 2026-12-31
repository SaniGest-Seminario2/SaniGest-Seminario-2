package com.sanigest.billing.exceptions;

/** Errors of the voided range: a single text per situation, for whoever raises or maps them. */
public final class VoidedRangeErrors {

    public static final String NOT_FOUND = "The void does not exist in the company";
    public static final String NOT_REJECTED = "Only a void rejected by the DGII can be resent";

    private VoidedRangeErrors() {}
}
