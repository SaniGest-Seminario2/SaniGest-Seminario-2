package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the reconciliation: a single text per situation, for whoever raises or maps them. */
public final class ReconciliationErrors {

    public static final String NOT_IN_PLAN = "plan: reconciliationNotInPlan";
    /** Same message if it does not exist, if it belongs to another account or if the id is not a UUID. */
    public static final String LINE_NOT_FOUND = "The bank statement line does not exist";
    public static final String CASH_ACCOUNT = "account: cashAccountStatement";
    public static final String ALREADY_RECONCILED = "The line or the movement is already reconciled";
    public static final String UNKNOWN_MOVEMENT = "movementIds: reconciliationUnknownMovement";
    public static final String DIFFERENT_TOTAL = "movementIds: reconciliationDifferentTotal";

    private ReconciliationErrors() {}

    public static ServiceException lineNotFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, LINE_NOT_FOUND);
    }
}
