package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the movement: a single text per situation, for whoever raises or maps them. */
public final class MovementErrors {

    public static final String DUPLICATE_SUBMISSION = "The movement is already being recorded";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The movement does not exist in the company";
    public static final String ALREADY_VOIDED = "The movement is already voided";
    public static final String ONLY_MANUAL = "onlyManualMovement";
    public static final String RECONCILED = "reason: movementReconciled";
    public static final String NO_SUPPORT = "The movement has no document";

    private MovementErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
