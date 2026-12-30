package com.sanigest.gateway.dtos;

/** Response of the collection: the receipt and the invoice's status after applying it. */
public record RegisteredPaymentBody(PaymentBody payment, String balance, String paymentStatus, long invoiceVersion,
    String isrWithheld, String itbisWithheld) {}
