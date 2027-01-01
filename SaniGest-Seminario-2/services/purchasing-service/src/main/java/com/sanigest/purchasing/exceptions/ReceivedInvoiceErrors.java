package com.sanigest.purchasing.exceptions;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

/** Errors of the received invoice: a single text per situation, for whoever raises or maps them. */
public final class ReceivedInvoiceErrors {

    public static final String NOT_SIMULATED = "The simulation is not available";
    public static final String NOT_FOUND = "The received invoice does not exist in the company";
    public static final String ALREADY_ANSWERED = "The invoice was already answered";
    public static final String HAS_PURCHASE = "decision: receivedInvoiceRecorded(number=%s)";
    public static final String SUPPLIER_NOT_FOUND = "supplierId: supplierNotFound";
    public static final String SUPPLIER_WITHOUT_TAX_ID = "supplierId: supplierWithoutTaxId";

    private ReceivedInvoiceErrors() {}

    public static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
