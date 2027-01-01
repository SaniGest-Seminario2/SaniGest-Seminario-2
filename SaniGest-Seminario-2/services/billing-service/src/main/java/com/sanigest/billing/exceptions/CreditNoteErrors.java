package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the credit note: a single text per situation, for whoever raises or maps them. */
public final class CreditNoteErrors {

    public static final String DUPLICATE_SUBMISSION = "The credit note is already being recorded";
    public static final String NOT_FOUND = "The credit note does not exist in the company";
    public static final String VERSION_CONFLICT = "The invoice changed";
    public static final String DRAFT = "invoiceId: creditNoteDraft";
    public static final String NOT_ACCEPTED =
        "invoiceId: creditNoteNotAccepted";
    public static final String UNKNOWN_LINE = "creditNoteUnknownLine";
    public static final String ONLY_LEFT = "creditNoteOnlyLeft(quantity=%s)";
    public static final String NO_AMOUNT = "lines: creditNoteNoAmount";
    public static final String REFUND_REQUIRED = "requiredInvoicePartlyPaid";
    public static final String NO_REFUND = "creditNoteNoRefund";
    public static final String NOT_REJECTED = "Only a credit note rejected by the DGII can be resent";

    private CreditNoteErrors() {}

    public static ServiceException invoiceNotFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, InvoiceErrors.NOT_FOUND);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
