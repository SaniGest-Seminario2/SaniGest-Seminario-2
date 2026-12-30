package com.sanigest.gateway.dtos;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.Values;

/** Response of the collection: the receipt and the invoice's status after applying it. */
public record RegisteredPaymentBody(
    PaymentBody payment,
    String balance,
    @Values(of = InvoicePaymentStatus.class) String paymentStatus,
    long invoiceVersion,
    String isrWithheld,
    String itbisWithheld
) {}
