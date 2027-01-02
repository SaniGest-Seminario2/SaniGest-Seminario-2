package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the quote: a single text per situation, for whoever raises or maps them. */
public final class QuoteErrors {

    public static final String PAST_DATE = "dateInPast";
    public static final String DUPLICATE_SUBMISSION = "The quote is already being recorded";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The quote does not exist in the company";
    public static final String VERSION_CONFLICT = "The quote was changed by another user";
    public static final String REJECTED = "The quote is rejected";
    public static final String INVOICED = "The quote was already turned into an invoice and cannot be changed";
    public static final String EXPIRED = "The quote expired";
    public static final String NOT_REJECTED = "The quote is not rejected";

    private QuoteErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
