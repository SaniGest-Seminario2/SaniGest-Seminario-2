package com.sanigest.billing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the invoice: a single text per situation, for whoever raises or maps them. */
public final class InvoiceErrors {

    public static final String TAX_ID_REQUIRED = "customerTaxIdRequired";
    public static final String RECEIPT_NOT_ENABLED = "receiptNotEnabled";
    public static final String INSUFFICIENT_STOCK = "insufficientStock(available=%s)";
    public static final String LOT_EXPIRED = "lotExpired";
    public static final String LOT_NOT_TRACKED = "lotNotTracked";
    public static final String SERIAL_NOT_TRACKED = "serialNotTracked";
    public static final String FUTURE_DATE = "dateInFuture";
    public static final String DUPLICATE_SUBMISSION = "The invoice is already being recorded";
    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "The invoice does not exist in the company";
    public static final String VERSION_CONFLICT = "The invoice was changed by another user";
    public static final String ALREADY_ISSUED = "The invoice is already issued and cannot be edited";
    public static final String NOT_REJECTED = "Only an electronic invoice rejected by the DGII can be resent";
    public static final String BUYER_REQUIRED =
        "customerId: buyerRequired";

    private InvoiceErrors() {}

    public static ServiceException alreadyIssued() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ISSUED);
    }

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
