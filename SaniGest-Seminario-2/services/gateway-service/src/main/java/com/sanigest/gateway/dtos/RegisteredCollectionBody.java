package com.sanigest.gateway.dtos;

/** Respuesta del cobro en caja: el cobro, la factura y el turno después de aplicarlo. */
public record RegisteredCollectionBody(CashCollectionBody collection, Invoice invoice, Session session) {

    public record Invoice(String balance, String paymentStatus, long invoiceVersion) {}

    public record Session(CashSessionTotalsBody totals, long version) {}
}
