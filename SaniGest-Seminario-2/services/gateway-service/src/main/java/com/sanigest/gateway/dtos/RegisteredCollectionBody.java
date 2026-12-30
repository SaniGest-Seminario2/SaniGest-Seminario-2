package com.sanigest.gateway.dtos;

import com.sanigest.contract.billing.v1.InvoicePaymentStatus;
import com.sanigest.gateway.openapi.Values;

/** Response of the register collection: the collection, the invoice and the shift after applying it. */
public record RegisteredCollectionBody(CashCollectionBody collection, Invoice invoice, Session session) {

    public record Invoice(
        String balance,
        @Values(of = InvoicePaymentStatus.class) String paymentStatus,
        long invoiceVersion
    ) {}

    public record Session(CashSessionTotalsBody totals, long version) {}
}
