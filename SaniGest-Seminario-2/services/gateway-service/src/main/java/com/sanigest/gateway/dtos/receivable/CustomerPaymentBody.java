package com.sanigest.gateway.dtos.receivable;

/** A customer's collection and the invoice it lowered. */
public record CustomerPaymentBody(String invoiceId, String invoiceNumber, PaymentBody payment) {}
