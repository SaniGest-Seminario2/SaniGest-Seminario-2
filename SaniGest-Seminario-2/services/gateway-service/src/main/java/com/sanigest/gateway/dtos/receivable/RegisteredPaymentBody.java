package com.sanigest.gateway.dtos.receivable;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.AllowedValues;

/** Response of the collection: the receipt and the invoice's status after applying it. */
public record RegisteredPaymentBody(
    PaymentBody payment,
    String balance,
    @AllowedValues(of = InvoicePaymentStatus.class) String paymentStatus,
    long invoiceVersion,
    String isrWithheld,
    String itbisWithheld
) {}
