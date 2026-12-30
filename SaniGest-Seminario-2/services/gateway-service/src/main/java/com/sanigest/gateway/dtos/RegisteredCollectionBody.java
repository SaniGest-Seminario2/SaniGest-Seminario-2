package com.sanigest.gateway.dtos;

/** Response of the register collection: the collection, the invoice and the shift after applying it. */
public record RegisteredCollectionBody(CashCollectionBody collection, Invoice invoice, Session session) {

    public record Invoice(String balance, String paymentStatus, long invoiceVersion) {}

    public record Session(CashSessionTotalsBody totals, long version) {}
}
