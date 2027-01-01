package com.sanigest.purchasing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the supplier note: a single text per situation, for whoever raises or maps them. */
public final class SupplierNoteErrors {

    public static final String DUPLICATE_SUBMISSION = "The note is already being recorded";
    public static final String VERSION_CONFLICT = "The operation changed";
    public static final String DRAFT = "purchaseId: supplierNoteDraft";
    public static final String WITHOUT_NCF = "purchaseId: supplierNoteWithoutNcf";
    public static final String DUPLICATE_NCF = "ncfRepeatedInNote(number=%s)";
    public static final String OVER_TOTAL = "supplierNoteOverTotal(amount=%s)";
    public static final String OVER_ITBIS = "supplierNoteOverItbis(amount=%s)";
    public static final String OVER_TAX = "supplierNoteOverTax(amount=%s)";
    public static final String MONEY_REQUIRED = "requiredNoteMovesMoney";
    public static final String NO_MONEY = "supplierNoteNoMoney";
    public static final String NOT_RECEIVED = "supplierNoteNotReceived";
    public static final String OVER_RECEIVED = "supplierNoteOverReceived(quantity=%s)";

    private SupplierNoteErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, PurchaseErrors.NOT_FOUND);
    }
}
