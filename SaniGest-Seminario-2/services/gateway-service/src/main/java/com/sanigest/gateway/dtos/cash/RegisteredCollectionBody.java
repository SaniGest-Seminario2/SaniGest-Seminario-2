package com.sanigest.gateway.dtos.cash;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.AllowedValues;

/** Response of the register collection: the collection, the invoice and the shift after applying it. */
public record RegisteredCollectionBody(CashCollectionBody collection, Invoice invoice, Session session) {

    public record Invoice(
        String balance,
        @AllowedValues(of = InvoicePaymentStatus.class) String paymentStatus,
        long invoiceVersion
    ) {}

    public record Session(CashSessionTotalsBody totals, long version) {}
}
